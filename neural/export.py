"""Check frozen native weights, ONNX CPU output and ordering on real development observations."""
import argparse
import json
from pathlib import Path
import time
import numpy as np
import torch
import onnx
import onnxruntime as ort
from .train import ROOT, DIM, Net, Batch, episodes, sha, save, load, export, parity

FEATURES = [
    'worker_to_site/1000','home_to_site/1000','visible','center_to_site/1000',
    'worker_to_home/1000','engineer_explorer','recently_lost','claim_within_500',
    'neighbors_within_300/3','nearest_visible_enemy/2000_max1',
    'public_rival_known','rival_start_to_site/1600_zero_if_unknown',
    'home_to_site/home_to_center','alarm','tick/9000','cash/4000','workers/6',
    'mines/6','claims/3','army/10','islands','maritime','remote_fields','cluster',
    'rich','air_count/5','pool_count/32','nearby/5','previous_assignment_signed','fraction_time_left'
]


def check(name,live=None):
    path=ROOT/name
    ckpt=torch.load(path/'model.pt',map_location='cpu',weights_only=True)
    model=Net().eval()
    model.load_state_dict(ckpt['model'])
    export(model,path/'roundtrip.bin')
    if sha(path/'actor.bin')!=sha(path/'roundtrip.bin') or sha(path/'actor.bin')!=ckpt['weights']:
        raise ValueError('Bad checkpoint roundtrip')
    game=ROOT/'teacher1'
    events=[e for r,es in episodes(game,'dev','shadow') for e in es]
    b=Batch(events,'cpu')
    target=path/'policy.onnx'
    tile=48
    torch.onnx.export(model.actor,torch.zeros(1,tile,DIM),target,opset_version=17,
                      input_names=['candidates'],output_names=['scores'],dynamo=False)
    onnx.checker.check_model(str(target))
    opt=ort.SessionOptions()
    opt.intra_op_num_threads=1
    session=ort.InferenceSession(str(target),opt,providers=['CPUExecutionProvider'])
    # Scores are independent per row. Drop padding before a single global softmax.
    with torch.no_grad():
        logits=model.logits(b).numpy()
    timings=[]
    maxerr=0.
    same=0
    for i,e in enumerate(events):
        rows=np.array([a[4] for a in e[-1]],dtype=np.float32)
        n=len(rows)
        chunks=np.zeros(((n+tile-1)//tile,tile,DIM),np.float32)
        chunks.reshape(-1,DIM)[:n]=rows
        start=time.perf_counter_ns()
        scores=np.concatenate([session.run(None,{'candidates':c[None]})[0].ravel() for c in chunks])[:n]
        timings.append((time.perf_counter_ns()-start)/1000)
        maxerr=max(maxerr,float(np.abs(scores-logits[i,:n]).max()))
        same+=int(np.argmax(scores)==np.argmax(logits[i]))
    if maxerr>=.0002 or same/len(events)<.995:
        raise ValueError(('ONNX mismatch',same,maxerr))
    report=dict(sha256=sha(target),actor=sha(path/'actor.bin'),features=FEATURES,
                schema=1,shape=[1,tile,DIM],padding='discard before global softmax',max_scaled=4,
                opset=17,observations=len(events),equal_argmax=same,max_error=maxerr,
                cpu_p50_p95_us=np.percentile(timings,[50,95]).tolist(),bytes=target.stat().st_size)
    if live:
        root=ROOT/live
        p=load(root/'plan.json')
        if p['models']['actor']!=ckpt['weights']:
            raise ValueError('Wrong release')
        events=[e for r,es in episodes(root,p['config']['split'],p['config']['mode']) for e in es]
        report.update(java=parity(model,Batch(events,'cpu')),java_events=len(events),
                      java_p50_p95_us=np.percentile([e[6]/1000 for e in events],[50,95]).tolist())
    save(path/'export.json',report)
    print({k:v for k,v in report.items() if k!='features'})


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('model')
    parser.add_argument('--live')
    args=parser.parse_args()
    check(args.model,args.live)
