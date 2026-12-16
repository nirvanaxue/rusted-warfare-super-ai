"""Test a portable single-step policy with the frozen six-callback forecast in the inference graph."""
import argparse
import time
import onnx
import onnxruntime as ort
import numpy as np
import torch
from .intent import Policy,Forecast,Trajectories,parity,traces,TYPES,WEIGHTS,ARENA,H,save,sha,load


class Step(torch.nn.Module):
    def __init__(self,net,pred):
        super().__init__()
        self.cell=net.body
        self.gru=net.gru
        self.head=net.head
        self.forecast=pred

    def forward(self,state,legal,prior):
        prediction=self.forecast(state).sigmoid()
        x=torch.cat((state,legal,prediction),dim=1)
        if self.gru:
            _,h=self.cell(x[:,None,:],prior[None,:,:])
            h=h[0]
        else:h=self.cell(x).tanh()+prior*0.
        y=self.head(h)
        return y[:,:17].masked_fill(legal<.5,-1.e9),y[:,17],h,prediction


def export(name,run):
    dest=WEIGHTS/name
    p=torch.load(dest/'policy.pt',weights_only=True,map_location='cpu')
    if p['forecast']!=sha(WEIGHTS/'look0'/'forecast.bin'):raise ValueError('changed forecaster')
    pred=Forecast(False)
    pred.load_state_dict(torch.load(WEIGHTS/'look0'/'checkpoint.pt',weights_only=True,map_location='cpu')['network'])
    model=Policy(p['gru'])
    model.load_state_dict(p['network'])
    model.export(dest/'restored.bin',p['scope'])
    if sha(dest/'restored.bin')!=sha(dest/'actor.bin'):raise ValueError('changed weights')
    step=Step(model,pred).eval()
    file=dest/'step.onnx'
    torch.onnx.export(step,(torch.zeros(1,65),torch.ones(1,17),torch.zeros(1,H)),file,
                      input_names=['state','legal','prior'],output_names=['logits','value','state_out','forecast'],
                      opset_version=17,dynamo=False)
    onnx.checker.check_model(str(file))
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=1
    sess=ort.InferenceSession(str(file),opts,providers=['CPUExecutionProvider'])
    records=traces(run,name,'verify')
    b=Trajectories(records,'cpu')
    check=parity(model,b)
    with torch.no_grad():
        logits,values=model(b.x)
    x=b.x.numpy()
    same=illegal=changed=0
    timing=[]
    worst=0
    for i,g in enumerate(records):
        h=np.zeros((1,H),np.float32)
        for j in range(len(g['x'])):
            features=x[i,j:j+1,:65]
            mask=x[i,j:j+1,65:82]
            t=time.perf_counter_ns()
            z,v,h,f=sess.run(None,{'state':features,'legal':mask,'prior':h})
            timing.append((time.perf_counter_ns()-t)/1000)
            worst=max(worst,float(np.abs(z-logits[i,j].numpy()).max()),
                      abs(float(v[0])-float(values[i,j])),float(np.abs(f-x[i,j,82:]).max()))
            if bool(b.free[i,j]):
                choice=int(z.argmax())
                same+=int(choice==int(b.a[i,j]))
                illegal+=int(not mask[0,choice])
                if p['gru']:
                    reset=sess.run(None,{'state':features,'legal':mask,'prior':h*0})[0]
                    changed+=int(choice!=int(reset.argmax()))
    result=dict(actor=name,sha256=sha(file),size=file.stat().st_size,obs_width=65,hidden=H,
                source=run,source_sha=sha(ARENA/run/'report.json'),scope=p['scope'],
                types=['keep']+TYPES[1:],prior=check,statistics=b.stats,correct=same,illegal=illegal,
                max_error=worst,reset_changes=changed,latency_desktop_us=np.percentile(timing,[50,95,99]).tolist())
    print(name,result['statistics']['choices'],same,illegal,worst,changed,flush=True)
    save(dest/'parity.json',result)
    if illegal or worst>=.00025 or same/b.stats['choices']<.995:raise ValueError('numerical divergence')


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('run')
    a=p.parse_args()
    export(a.name,a.run)
