"""Fit a relative placement preference on available player examples. No opponent observations."""
from __future__ import annotations
from collections import Counter, defaultdict
import math
from math import dist
import hashlib
import struct
import json
import random
from pathlib import Path
import argparse

import numpy as np
import torch
from torch import nn
from .human import xy,center,kind,snapshot,NAMES,ROLES,verify
from ..field import arena,ARENA,sha

D,H,N=22,24,16


def features(home,target,role,q,sites):
    ex,ey=q[0]-home[0],q[1]-home[1]
    span=max(1,dist(home,target))
    front=(ex*(target[0]-home[0])+ey*(target[1]-home[1]))/span
    across=(ey*(target[0]-home[0])-ex*(target[1]-home[1]))/span
    nearest=kin=fort=shop=mine=850
    adjacent=cover=line=aligned=0
    for k,a in sites:
        u,v=abs(q[0]-a[0]),abs(q[1]-a[1])
        d=math.hypot(u,v)
        nearest=min(nearest,d)
        if k==role:
            kin=min(kin,d)
            if d<=245:adjacent+=1
            if min(u,v)<3 and d<=210:line+=1
            if min(u,v)<3 and d<=480:aligned+=1
        if k>=4:
            fort=min(fort,d)
            if d<=290:cover+=1
        if k in (0,1,2,3):shop=min(shop,d)
        if k==-2:mine=min(mine,d)
    return [float(role==i) for i in range(7)]+[min(2,math.hypot(ex,ey)/800),
            max(-1,min(2,front/750)),min(2,abs(across)/600),max(-.25,min(1,front/span)),nearest/850,kin/850,
            fort/850,shop/850,mine/850,min(1,adjacent/6),min(1,cover/6),min(1,line/2),min(1,aligned/5),
            float(0<kin<=85),float(0<nearest<48)]


def examples(name):
    # Candidate alternatives are other historically occupied building coordinates at this player's seat.
    # They are proxies for preference, not a claim that every rejected coordinate was legal that frame.
    v=snapshot(name)
    assert [len(x['structures'])>=1 for x in v[0]['teams']]==[True,True]
    home,target=map(center,v[0]['teams'])
    player=[e['teams'][0]['structures']for e in v]
    first={}
    used=set()
    valid=set()
    for tick,buildings in enumerate(player):
        for unit in buildings:
            k=kind(unit['type'])
            if k<0:continue
            first.setdefault(unit['id'],(tick,k,xy(unit)))
            if unit['progress']>=1:valid.add(unit['id'])
    coords=sorted(set(q for uid,(t,k,q) in first.items() if uid in valid))
    examples=[]
    for uid,(t,k,q) in first.items():
        if not t or uid not in valid or (k,q) in used:continue
        used.add((k,q))
        sites=[(-2 if u['type'].startswith('extractor') else kind(u['type']),xy(u)) for u in player[t-1]]
        # Same-command constructions first visible on the same sample are not features for one another.
        feasible=[a for a in coords if a!=q and not any(dist(a,w)<36 for _,w in sites)]
        if len(feasible)<3:continue
        deterministic=random.Random(238241+t*17+k*31+len(examples))
        deterministic.shuffle(feasible)
        negative=feasible[:N-1]
        x=[features(home,target,k,w,sites) for w in [q]+negative]
        examples.append(dict(game=name,t=t,k=k,x=x))
    return examples


def partition(rows):
    # Keep batches first seen at the same pre-order snapshot together. Contiguous tail per replay.
    result=[]
    for n in NAMES:
        game=[e for e in rows if e['game']==n]
        stop=game[int(len(game)*.74)]['t']
        result.append(([q for q in game if q['t']<stop],[q for q in game if q['t']>=stop]))
    return [sum(groups,[]) for groups in zip(*result)]


def form(rows):
    x=torch.zeros(len(rows),N,D)
    mask=torch.ones(len(rows),N,dtype=torch.bool)
    for i,q in enumerate(rows):
        length=len(q['x'])
        x[i,:length]=torch.tensor(q['x'])
        mask[i,:length]=False
    return x,mask


def describe(values,mask):
    z=values.masked_fill(mask,-1.e9)
    target=values[:,0:1]
    ranks=(z>target).float().sum(1)+.5*((z==target).float().sum(1)-1)
    prob=1-ranks/((~mask).sum(1)-1)
    return dict(count=len(z),pairs=int((~mask).sum()-len(z)),pair_preference=prob.mean().item(),
                median_rank=1+ranks.median().item(),loss=-z.log_softmax(1)[:,0].mean().item(),
                first=int((ranks==0).sum()),top3=int((ranks<3).sum()))


def fit(train,test,seed):
    torch.manual_seed(seed)
    model=nn.Sequential(nn.Linear(D,H),nn.Tanh(),nn.Linear(H,1,bias=False))
    a,mask=form(train)
    b,hold=form(test)
    optimizer=torch.optim.AdamW(model.parameters(),lr=.014,weight_decay=.02)
    for epoch in range(110):
        logits=model(a).squeeze(-1).masked_fill(mask,-1.e9)
        loss=-logits.log_softmax(1)[:,0].mean()
        optimizer.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(),2.0)
        optimizer.step()
    with torch.no_grad():
        stats=dict(train=describe(model(a).squeeze(-1),mask),held=describe(model(b).squeeze(-1),hold),
                   near_home=describe(-b[:,:,7],hold),near_type=describe(-b[:,:,12],hold),
                   row=describe(b[:,:,18]+b[:,:,20]-.2*b[:,:,12],hold))
    return model,stats


def export(model,path):
    with path.open('wb') as f:
        f.write(struct.pack('>iii',0x43544750,D,H))
        for v in model.parameters():f.write(v.detach().numpy().astype('>f4').tobytes())


def run(label):
    folder=ARENA/'weights'/label
    folder.mkdir(exist_ok=False)
    torch.set_num_threads(1)
    for n in NAMES:verify(n)
    samples=sum((examples(n) for n in NAMES),[])
    a,b=partition(samples)
    model,statistics=fit(a,b,93018)
    baseline={}
    for name in NAMES:
        _,m=fit([s for s in samples if s['game']!=name],[s for s in samples if s['game']==name],93018)
        baseline[name]=m
    save=folder/'plot.bin'
    export(model,save)
    torch.save(dict(model=model.state_dict(),width=D,hidden=H),folder/'plot.pt')
    print('held',statistics)
    print('cross-map',[(k,q['held']['count'],q['held']['pair_preference'])for k,q in baseline.items()])
    observations={}
    for name,rows in [('train',a),('later',b)]:
        observations[name]={n:Counter(ROLES[q['k']]for q in rows if q['game']==n)for n in NAMES}
    print(observations)
    result=dict(seed=93018,inputs=D,hidden=H,groups=observations,statistics=statistics,transfer=baseline,
                source=sha(Path(__file__)),weights=sha(save),optimizer='AdamW',epochs=110,rate=.014)
    arena.write(folder/'report.json',result)


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('name');run(p.parse_args().name)
