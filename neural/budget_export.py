"""Frozen single-step M0/M1 inference. No Android build is run by this check."""
import argparse
import numpy as np
import torch
import onnx
import onnxruntime as ort
from .recurrent import Actor,ACTIONS,ROOT,load,save,sha,D,H,N,games,Batch,verify


class Single(torch.nn.Module):
    def __init__(self,m):
        super().__init__()
        self.body=m.body
        self.recurrent=m.recurrent
        self.head=m.head

    def forward(self,features,legal,prior):
        x=torch.cat((features,legal),dim=1)
        if self.recurrent:
            _,state=self.body(x.unsqueeze(1),prior.unsqueeze(0))
            new=state[0]
        else:
            new=self.body(x).tanh()+prior*0
        output=self.head(new)
        return output[:,:N].masked_fill(legal<.5,-1e9),output[:,N],new


def run(model,source):
    root=ROOT/model
    ckpt=torch.load(root/'checkpoint.pt',weights_only=True,map_location='cpu')
    m=Actor(ckpt['recurrent']).eval()
    m.load_state_dict(ckpt['net'])
    m.export(root/'check.bin')
    if sha(root/'check.bin')!=sha(root/'actor.bin') or ckpt['actor']!=sha(root/'actor.bin'):
        raise ValueError('Changed model')
    step=Single(m).eval()
    dst=root/'step.onnx'
    torch.onnx.export(step,(torch.zeros(1,D),torch.ones(1,N),torch.zeros(1,H)),dst,
                      input_names=['features','legal','prior'],output_names=['scores','value','state'],
                      opset_version=17,dynamo=False)
    onnx.checker.check_model(str(dst))
    cfg=ort.SessionOptions()
    cfg.intra_op_num_threads=1
    session=ort.InferenceSession(str(dst),cfg,providers=['CPUExecutionProvider'])
    plan=load(ROOT/source/'plan.json')
    if plan['models'].get('actor')!=ckpt['actor']:raise ValueError('Wrong checkpoint')
    b=Batch(games(source,plan['config']['split'],plan['config']['budget'],True),'cpu')
    java=verify(m,b)
    with torch.no_grad():
        logits,values=m(b.x)
    err=0
    same=0
    unmasked=0
    xs=b.x.numpy()
    changed=0
    for i in range(len(xs)):
        prior=np.zeros((1,H),np.float32)
        for t in range(int(b.real[i].sum())):
            features=xs[i,t:t+1,:D]
            legal=xs[i,t:t+1,D:]
            inp={'features':features,'legal':legal,'prior':prior}
            y,v,prior=session.run(None,inp)
            err=max(err,float(np.max(np.abs(y-logits[i,t].numpy()))),abs(float(v[0])-float(values[i,t])))
            if not legal[0,np.argmax(y)]:unmasked+=1
            if bool(b.valid[i,t]):
                same+=int(np.argmax(y)==int(logits[i,t].argmax()))
                if ckpt['recurrent']:
                    reset=session.run(None,dict(inp,prior=np.zeros_like(prior)))[0]
                    changed+=int(np.argmax(reset)!=np.argmax(y))
    result=dict(source=source,java=java,slots=b.stats['steps'],free=b.stats['choices'],same=same,
                state_reset_changes=changed,invalid=unmasked,maximum_error=err,
                network=sha(dst),bytes=dst.stat().st_size,checkpoint=ckpt['actor'],actions=ACTIONS)
    print(result,flush=True)
    save(root/'parity.json',result)
    if err>.0005 or unmasked or same/b.stats['choices']<.995:raise ValueError('ONNX parity')


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('name')
    parser.add_argument('batch')
    a=parser.parse_args()
    run(a.name,a.batch)
