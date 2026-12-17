"""Verify an exported predictor against FP32 PyTorch and runtime Java observations."""
from __future__ import annotations
import argparse,re,json
import numpy as np
import torch,onnx,onnxruntime as ort
from .train import network,export,D
from ..fieldstats import ARENA,load_batch,arena,log,sha

def validate(label,batches):
    path=ARENA/'weights'/label
    want=sha(path/'clash.bin')
    m=network()
    m.load_state_dict(torch.load(path/'clash.pt',map_location='cpu',weights_only=True))
    export(m,path/'readback.bin')
    if sha(path/'readback.bin')!=want:raise ValueError('bad binary')
    acts=[]
    refs={}
    for k in batches:
        n='town_x_'+k
        p,r=load_batch(n)
        if p['models']['clash']!=want:raise ValueError('wrong weights')
        refs[k]=sha(ARENA/n/'report.json')
        for item in r:
            if not item['verified']:raise ValueError('faulty')
            if not any(q in item['arm'] for q in ('seaJudge','seaObserve','seaPursuit')):continue
            txt=log(n,item)
            for row in re.findall(rf"^X_PROB {item['team']} \d+ (.*)$",txt,re.M):
                s,x=row.split(' ',1)
                acts.append((float(s),json.loads(x)))
    if not acts:raise ValueError('no traces')
    x=np.array([z for _,z in acts],dtype='f')
    y=np.array([v for v,_ in acts],dtype='f')
    clf=torch.nn.Sequential(m,torch.nn.Sigmoid()).eval()
    with torch.no_grad():t=clf(torch.from_numpy(x)).numpy().reshape(-1)
    file=path/'clash.onnx'
    torch.onnx.export(clf,(torch.zeros(1,D),),file,opset_version=17,dynamo=False,input_names=['formation'],
           output_names=['favorable'],dynamic_axes={'formation':{0:'samples'},'favorable':{0:'samples'}})
    onnx.checker.check_model(str(file))
    opts=ort.SessionOptions();opts.intra_op_num_threads=1
    s=ort.InferenceSession(str(file),opts,providers=['CPUExecutionProvider'])
    out=s.run(None,{'formation':x})[0].reshape(-1)
    e=[float(np.max(abs(v-t))) for v in [y,out]]
    if not np.isfinite(e).all() or max(e)>1e-5:raise ValueError(e)
    result=dict(weights=want,onnx=sha(file),examples=len(acts),batches=refs,java_error=e[0],onnx_error=e[1])
    arena.write(path/'parity.json',result)
    print(result)

if __name__=='__main__':
    a=argparse.ArgumentParser();a.add_argument('label');a.add_argument('batches',nargs='+')
    q=a.parse_args();validate(q.label,q.batches)
