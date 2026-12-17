"""Map-family split, equal match weighting. Predict a favorable visible exchange in the next 15 seconds."""
from __future__ import annotations
import struct, json, argparse, math
from collections import Counter
from pathlib import Path
import numpy as np
import torch
from torch import nn
from ..field import ARENA,sha,arena

D,H=36,32
VALID={9,20,38}
TEST={4,23,26,37}
SEED=371518

def network(width=H):
    if not width:return nn.Linear(D,1)
    return nn.Sequential(nn.Linear(D,width),nn.Tanh(),nn.Linear(width,1))

def export(net,path):
    with path.open('wb')as out:
        out.write(struct.pack('>iii',0x43544c31,D,H))
        for v in net.parameters():out.write(v.detach().cpu().numpy().astype('>f4').tobytes())

def setup(rows):
    matches=Counter(q[1] for q in rows)
    x=torch.tensor([q[6:]for q in rows],dtype=torch.float32)/1000
    y=torch.tensor([q[5]>q[4]for q in rows],dtype=torch.float32)
    w=torch.tensor([1./matches[q[1]] for q in rows],dtype=torch.float32)
    w=w/w.mean()
    if len(x)<100 or not torch.isfinite(x).all() or x.shape[1]!=D:raise ValueError('examples')
    return x,y,w

def metrics(z,data):
    x,y,w=data
    acc=((z>=0)==y.bool()).float()
    loss=nn.functional.binary_cross_entropy_with_logits(z,y,reduction='none')
    avg=lambda v:float((w*v).mean())
    z=z.sigmoid()
    sure=z>=.75;avoid=z<=.25
    share=lambda g: float((y[g]*w[g]).sum()/w[g].sum()) if g.sum() else None
    return dict(n=len(y),accuracy=avg(acc),nll=avg(loss),brier=avg((z-y)**2),prior=avg(y),
                positive=dict(n=int(sure.sum()),observed=share(sure)),
                negative=dict(n=int(avoid.sum()),observed=share(avoid)))

def fit(sets,h):
    torch.manual_seed(SEED)
    m=network(h)
    best=float('inf');chosen=None;ii=0
    x,y,w=sets['train']
    opt=torch.optim.AdamW(m.parameters(),lr=.006 if h else .04,weight_decay=.013)
    for epoch in range(40):
        for batch in torch.randperm(len(x)).split(512):
            out=m(x[batch]).flatten()
            loss=nn.functional.binary_cross_entropy_with_logits(out,y[batch],weight=w[batch])
            opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(m.parameters(),1.)
            opt.step()
        with torch.no_grad():
            check=metrics(m(sets['valid'][0]).flatten(),sets['valid'])['nll']
            if check+1e-5<best:
                chosen={k:v.clone() for k,v in m.state_dict().items()}
                best=check;ii=epoch+1
    m.load_state_dict(chosen)
    m.eval()
    with torch.no_grad():report={k:metrics(m(d[0]).flatten(),d) for k,d in sets.items()}
    report['selected_epoch']=ii
    return m,report

def run(name,inputs):
    torch.set_num_threads(1)
    out=ARENA/'weights'/name
    groups={'train':[],'valid':[],'test':[]}
    source={}
    seen=set()
    for i,n in enumerate(inputs):
        file=ARENA/('x_'+n+'.json')
        data=arena.read(file)
        if sha(ARENA/data['name']/'report.json')!=data['source']:raise ValueError('source')
        source[n]=dict(sha=sha(file),games=data['matches'],streams=data['unique_streams'])
        for q in data['examples']:
            if len(inputs)>1:
                signature=(q[0],*q[2:])
                if signature in seen:continue
                seen.add(signature)
            key='test' if q[0] in TEST else 'valid' if q[0] in VALID else 'train'
            if q[0]>=8000 and len(inputs)>1:
                key='test' if q[0] in {8000,8009,8018,8027} else 'valid' if q[0] in {8003,8016} else 'train'
            q[1]+=100000*i
            groups[key].append(q)
    sets={k:setup(rows)for k,rows in groups.items()}
    family={k:sorted(set(q[0]for q in rows))for k,rows in groups.items()}
    if sum(map(len,family.values()))!=len(set().union(*family.values())):raise ValueError('leakage')
    out.mkdir(exist_ok=False)
    _,linear=fit(sets,0)
    m,learned=fit(sets,H)
    results={}
    for k,data in sets.items():
        x,y,w=data
        ratio=lambda a,b:(a-b)/(a+b+.01)
        b={'count':ratio(x[:,0],x[:,15]),'cost':ratio(x[:,1],x[:,16]),'compatible':x[:,33]}
        results[k]={n:metrics(v*3,data)for n,v in b.items()}
    torch.save(m.state_dict(),out/'clash.pt')
    export(m,out/'clash.bin')
    proof=dict(seed=SEED,epochs=40,inputs=D,width=H,features='visible contact within 555/455',weighting='per game',
        family=family,source=source,loader=sha(Path(__file__)),model=sha(out/'clash.bin'),simple=results,linear=linear,learned=learned)
    arena.write(out/'report.json',proof)
    print(family)
    for k in sets:
        print(k,len(groups[k]),{v:round(w['accuracy'],4)for v,w in results[k].items()},linear[k]['accuracy'],learned[k])
    print('weights',proof['model'])

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('tag');p.add_argument('inputs',nargs='+')
    a=p.parse_args();run(a.tag,a.inputs)
