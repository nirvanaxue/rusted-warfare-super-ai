"""Post-test calibration on actual dispatches. Neither predictor is updated here."""
from __future__ import annotations
import hashlib
import numpy as np
import torch
from .harbor import Batch,Crossing,MODELS,static_spawns,example,corpus
from .fieldstats import ARENA,load_batch,arena,sha
from .sea_gate import LOCK,FOLDER


def samples(rows,plan,starts,key):
    episodes=[]
    used=set()
    chosen=arena.read(LOCK)['arm']
    for r in rows:
        if not r['verified'] or r['split']!='blind_sea' or r['arm']!=chosen:continue
        f=FOLDER/plan['maps'][key[r['map']]]['name']
        if r['map'] not in starts:
            if sha(f)!=plan['maps'][key[r['map']]]['sha']:raise ValueError('Map changed')
            starts[r['map']]=static_spawns(f)
        obs,trips=example('sea_confirm',r,plan['jobs'][r['index']],starts[r['map']])
        if not trips:continue
        history=b''
        sequence=[]
        for x in obs:
            history=hashlib.sha256(history+x.tobytes()).digest()
            sequence.append(history)
        distinct=[]
        for j,q,y,v in trips:
            token=hashlib.sha256(sequence[j]+np.asarray(q,'f').tobytes()).digest()
            if token in used or not any(v):continue
            used.add(token)
            distinct.append((j,q,y,v))
        if distinct:episodes.append((obs[:distinct[-1][0]+1],distinct,r['family']))
    return episodes


def analyze():
    plan,rows=load_batch('sea_confirm')
    gate=arena.read(ARENA/'sea_confirm/gate.json')
    if gate['excluded'] or gate['lock']!=sha(LOCK) or gate['report']!=sha(ARENA/'sea_confirm/report.json'):
        raise ValueError('Review evaluation first')
    source=arena.read(MODELS/'sea_cross_m0/metrics.json')
    if plan['models']['seaM0']!=source['hash']:raise ValueError('Changed crossing model')
    if any(sha(ARENA/n/'report.json')!=h for n,h in source['inputs'].items()):raise ValueError('Changed reference data')
    train=Batch(corpus(list(source['inputs']),'train',set()),'cpu')
    if train.stats!=source['train']:raise ValueError('Different training corpus')
    fresh=Batch(samples(rows,plan,{},{m['id']:i for i,m in enumerate(plan['maps'])}),'cpu')
    result=dict(source=gate['report'],training=train.stats,test=fresh.stats,metrics={})
    probabilities={}
    for kind in ['m0','m1']:
        folder=MODELS/('sea_cross_'+kind)
        predictor=Crossing(kind=='m1').eval()
        predictor.load_state_dict(torch.load(folder/'state.pt',map_location='cpu',weights_only=True)['model'])
        readback=ARENA/('sea_readback_'+kind+'.bin')
        predictor.export(readback)
        if sha(readback)!=sha(folder/'cross.bin'):raise ValueError('Wrong checkpoint')
        with torch.no_grad():probabilities[kind]=predictor(fresh).sigmoid()
    tr=(train.q[:,0]*5).int().clamp(max=14)
    te=(fresh.q[:,0]*5).int().clamp(max=14)
    for col,k in enumerate(('arrive','complete','hold90')):
        means=torch.stack([(train.y[(tr==i)&train.valid[:,col],col].sum()+1)/
                    (((tr==i)&train.valid[:,col]).sum()+2) for i in range(15)])
        for lo in (0,.6):
            keep=fresh.valid[:,col] & (fresh.q[:,0]>=lo)
            y=fresh.y[keep,col]
            m=dict(n=len(y),rate=float(y.mean()),distance=float(((means[te[keep]]-y)**2).mean()))
            for name,z in probabilities.items():
                pred=z[keep,col]
                order=pred.argsort()
                n=max(1,len(y)//4)
                m[name]=dict(brier=float(((pred-y)**2).mean()),mean=float(pred.mean()),
                             low=float(y[order[:n]].mean()),high=float(y[order[-n:]].mean()))
            result['metrics'][k+('_far' if lo else '')]=m
            print(k,lo,len(y),m['distance'],m['m0']['brier'],m['m1']['brier'])
    arena.write(ARENA/'sea_calibration.json',result)


if __name__=='__main__':analyze()
