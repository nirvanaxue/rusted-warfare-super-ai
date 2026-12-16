"""Cross-check the Android-compatible evaluator against held native traces and ONNX."""
import argparse
import json
import re
import numpy as np
import torch
from torch import nn
import onnx
import onnxruntime as ort
from .apprentice import D,H,export
from ..fieldstats import ARENA,load_batch,log,sha,arena


def run(label,games):
    path=ARENA/'weights'/label
    data=torch.load(path/'plot.pt',weights_only=True,map_location='cpu')
    model=nn.Sequential(nn.Linear(D,H),nn.Tanh(),nn.Linear(H,1,bias=False)).eval()
    model.load_state_dict(data['model'])
    export(model,path/'readback.bin')
    if sha(path/'readback.bin')!=sha(path/'plot.bin'):raise ValueError('readback')
    traces=[]
    records={}
    for name in games:
        p,rs=load_batch(name)
        if sha(path/'plot.bin')!=p['models']['urban']:raise ValueError('model source')
        records[name]=sha(ARENA/name/'report.json')
        for r in rs:
            if not r['verified'] or 'seaTutor' not in r['arm']:continue
            text=log(name,r)
            for s in re.findall(rf'^TOWN_SCORE {r["team"]} \d+ (.+)$',text,re.M):
                value,x=s.split(' ',1)
                traces.append((float(value),json.loads(x)))
    if not traces:raise ValueError('no learned placements')
    x=np.asarray([e[1]for e in traces],dtype='f')
    y=np.asarray([e[0]for e in traces],dtype='f')
    with torch.no_grad():s=model(torch.from_numpy(x)).numpy().flatten()
    exported=path/'plot.onnx'
    torch.onnx.export(model,(torch.zeros(1,D),),exported,input_names=['site'],output_names=['raw'],
                      opset_version=17,dynamo=False,dynamic_axes={'site':{0:'sites'},'raw':{0:'sites'}})
    onnx.checker.check_model(str(exported))
    options=ort.SessionOptions()
    options.intra_op_num_threads=1
    session=ort.InferenceSession(str(exported),options,providers=['CPUExecutionProvider'])
    z=session.run(None,{'site':x})[0].reshape(-1)
    err=[float(abs(k-s).max()) for k in (y,z)]
    if not np.isfinite(err).all() or max(err)>1e-4:raise ValueError('native discrepancy')
    result=dict(scores=len(traces),distinct=np.unique(x,axis=0).shape[0],native=err[0],onnx=err[1],
                binary=sha(path/'plot.bin'),sources=records,graph=sha(exported))
    arena.write(path/'checks.json',result)
    print(result)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('games',nargs='+')
    a=p.parse_args()
    run(a.name,a.games)
