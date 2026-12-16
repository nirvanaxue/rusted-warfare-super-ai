"""Desktop numerical checks of one-step post-defense predictions; no mobile testing."""
import argparse
from collections import Counter
import numpy as np
import torch
import onnx
import onnxruntime as ort
from .outlook import load,save,sha,ARENA,Predict,unpack,log,load_batch,H,D,NAMES
import json


class Step(torch.nn.Module):
    def __init__(self,net):
        super().__init__()
        self.net=net

    def forward(self,features,prior):
        if self.net.gru:
            _,s=self.net.cell(features[:,None,:],prior[None,:,:])
            h=s[0]
        else:h=self.net.cell(features).tanh()+prior*0
        return self.net.head(h).sigmoid(),h


def audit(name,arch):
    root=ARENA/'weights'/('field_m'+arch)
    forecast=Predict(arch=='1')
    forecast.load_state_dict(torch.load(root/'model.pt',weights_only=True,map_location='cpu')['model'])
    forecast.dump(root/'readback.bin')
    if sha(root/'readback.bin')!=sha(root/'risk.bin'):raise ValueError('checkpoint')
    model=Step(forecast).eval()
    out=root/'outlook.onnx'
    torch.onnx.export(model,(torch.zeros(1,D),torch.zeros(1,H)),out,input_names=['observation','prior'],
                      output_names=['outlook','state'],opset_version=17,dynamo=False)
    onnx.checker.check_model(str(out))
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=1
    session=ort.InferenceSession(str(out),opts,providers=['CPUExecutionProvider'])
    p,rs=load_batch(name)
    if p['models']['risk'+arch]!=sha(root/'risk.bin'):raise ValueError('unmatched risk model')
    n=0
    total=0
    max_error=0.
    max_onnx=0.
    for r in rs:
        if not r['verified'] or 'risk'+arch not in r['arm'].split('+'):continue
        text=log(name,r)
        y=[json.loads(l[7:]) for l in text.splitlines() if l.startswith('F_RISK ')]
        x,_,_=unpack(name,r)
        if len(y)!=len(x) or not all(t==j*300+25 for j,(t,v) in enumerate(y)):raise ValueError('clock')
        with torch.no_grad():py=forecast(torch.from_numpy(x)[None]).sigmoid()[0].numpy()
        jvm=np.asarray([v for t,v in y])
        max_error=max(max_error,float(abs(py-jvm).max()))
        h=np.zeros((1,H),np.float32)
        for j,row in enumerate(x):
            probabilities,h=session.run(None,{'observation':row[None],'prior':h})
            max_onnx=max(max_onnx,float(abs(py[j]-probabilities[0]).max()))
        n+=1
        total+=len(y)
    metrics=dict(model=sha(out),source=name,outputs=NAMES,episodes=n,steps=total,java=max_error,onnx=max_onnx)
    print(metrics,flush=True)
    if not total or max(max_error,max_onnx)>.00025:raise ValueError('parity')
    save(root/'parity.json',metrics)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('source')
    a=p.parse_args()
    for k in '01':audit(a.source,k)
