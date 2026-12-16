"""Controlled observation intervention on CPU ONNX. No reward or fitting from these probes."""
from collections import Counter
from argparse import ArgumentParser
import numpy as np
import onnxruntime as ort
from .causal import data
from .league import ROOT,arena


def run(actor,source):
    cfg=ort.SessionOptions()
    cfg.intra_op_num_threads=1
    session=ort.InferenceSession(str(ROOT/actor/'step.onnx'),cfg,providers=['CPUExecutionProvider'])
    stat=Counter()
    shifts=[]
    examples=[]
    for r,job,d,g in data(source):
        if not r['replay_ok'] or r['split']!='dev':continue
        h=np.zeros((1,48),np.float32)
        def predict(x,m,state):
            return session.run(None,{'features':np.array([x],np.float32),'legal':np.array([m],np.float32),'prior':state})
        for i,e in enumerate(g['steps']):
            _,tick,x,m=e[:4]
            if i>=8 and m[4] and (m[6] or m[7]) and x[23]==0:
                def probe(pressure):
                    state=h.copy()
                    # Three earlier sightings with identical assets and masks. Vary observable mobile pressure only.
                    for event in g['steps'][i-3:i]:
                        z=event[2].copy()
                        z[18]=.4
                        z[19]=.5 if pressure else 0
                        z[22]=0
                        z[24]=max(z[24],(5 if pressure else 2)/12)
                        z[33]=1
                        state=predict(z,event[3],state)[2]
                    # Identical current observation and choices in both branches.
                    scores=predict(x,m,state)[0][0]
                    p=np.exp(scores-scores.max())
                    return p/p.sum()
                calm,rush=probe(False),probe(True)
                tv=float(np.abs(calm-rush).sum()/2)
                shifts.append(tv)
                stat['observations']+=1
                if calm.argmax()!=rush.argmax():
                    stat['changes']+=1
                    if len(examples)<5:examples.append([r['index'],tick,int(calm.argmax()),int(rush.argmax())])
            if i>=3: h=predict(g['steps'][i-3][2],g['steps'][i-3][3],h)[2]
    result=dict(actor=actor,source=source,observations=stat['observations'],changes=stat['changes'],
                mean_total_variation=float(np.mean(shifts)) if shifts else None,examples=examples)
    arena.write(ROOT/actor/'history.json',result)
    print(result)


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('source')
    p.add_argument('actors',nargs='+')
    args=p.parse_args()
    for name in args.actors:run(name,args.source)
