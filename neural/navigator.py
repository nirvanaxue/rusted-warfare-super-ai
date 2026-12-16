"""Forecast paired changes in eventual game score at the first investment fork."""
import argparse
import hashlib
from pathlib import Path
import struct
import numpy as np
import torch
from torch import nn
from .harbor import MODELS,where
from .fieldstats import ARENA,arena,load_batch,frames,tag,log,SCORE,re,sha
from .train import save

MODES=['seaPier','seaSeed','seaGuard+seaRoute','seaFleet']
BITS=[1,2,12,16]
INPUTS=24
WIDTH=16


def public(s,team):
    m=re.search(r'^SEA_MAP (\d+) (\d+) (\d+) (\d+) ([\d.E\-]+) (\d+) ([-\d.E]+)',s,re.M)
    n,off,sea,water,near,dist=map(float,m.groups()[1:])
    opening=re.search(rf'RWAI_SIEGE team={team} island_opening=(\w+) connected_pools=(\d+)/',s)
    terrain=re.search(rf'TIDE_TERRAIN team={team} local=(\d+) island=(\w+)',s)
    local=int(terrain[1])
    x=next(state for t,state,z in frames(s) if t==925)
    cap=max(n,1)
    return np.array([water,off/cap,sea/cap,min(2,n/24),min(2,dist/2800),min(2,near/6500),
        float(terrain[2]=='true'),min(2,local/6),local/cap,float(local<=1),float(near>=420),
        min(2,int(opening[2])/15),*map(x.__getitem__,[2,4,5,6,9,10,24,26,30,36,37,46])],'f')


def pairs():
    x=[];y=[];g=[];m=[];weights=[];index=[]
    for ref,active in [('sea_home','sea_homevariants'),('sea_basins','sea_experts')]:
        source,rows=load_batch(ref)
        dest,arms=load_batch(active)
        ready={(tag(q),q['arm']):q for q in arms if q['verified']}
        for r in rows:
            if not r['verified']:continue
            arm=[ready.get((tag(r),'net0+'+k))for k in MODES]
            if None in arm:continue
            if any(source['jobs'][r['index']]['match']!=dest['jobs'][a['index']]['match'] for a in arm):
                raise ValueError('not paired')
            before=log(ref,r)
            def state(text):
                return [e for e in frames(text) if e[0]<=925]
            # The interventions start at 950. No future state, map identifier or seat is an input.
            first=state(before)
            for a in arm:
                if state(log(active,a))!=first:raise ValueError(('different prefix',r['index']))
            x.append(public(before,r['team']))
            y.append([SCORE[a['outcome']]-SCORE[r['outcome']] for a in arm])
            weights.append([1. if a['command_sha']!=r['command_sha'] else .3 for a in arm])
            g.append(r['family']);m.append(where(r)=='train')
            index.append([r['map'],r['side']])
    return np.array(x),np.array(y,'f'),np.array(g),np.array(m),np.array(weights,'f'),index


def fit(x,y,w):
    torch.manual_seed(42613)
    model=nn.Sequential(nn.Linear(INPUTS,WIDTH),nn.Tanh(),nn.Linear(WIDTH,len(MODES)))
    opt=torch.optim.AdamW(model.parameters(),lr=.013,weight_decay=.04)
    for _ in range(72):
        opt.zero_grad(set_to_none=True)
        error=((model(x)-y)**2*w).mean()+.001*sum(p.square().sum() for p in model.parameters())
        error.backward()
        opt.step()
    return model


def evaluate(x,y,z):
    # Defer to the unmodified plan if the predicted preference is too small.
    v=np.column_stack([np.full(len(x),.06),z])
    v[(x[:,0]<.065)|(x[:,2]<=0),1:]=-10
    v[x[:,6]==0,2:4]=-10
    k=v.argmax(1)
    chosen=np.column_stack([np.zeros(len(x)),y])[np.arange(len(x)),k]
    return dict(n=len(k),picks=np.bincount(k,minlength=5).tolist(),gains=float(chosen.mean()),
                always_pier=float(y[:,0].mean()),improved=int(sum(chosen>0)),regressed=int(sum(chosen<0)))


def train(label):
    x,y,g,m,w,index=pairs()
    if set(g[m])&set(g[~m]):raise ValueError('leakage')
    xx,yy,ww=map(torch.from_numpy,(x,y,w))
    loo=np.zeros_like(y)
    for group in sorted(set(g[m])):
        subset=m & (g!=group)
        net=fit(xx[subset],yy[subset],ww[subset])
        with torch.no_grad():loo[g==group]=net(xx[g==group]).numpy()
    model=fit(xx[m],yy[m],ww[m])
    with torch.no_grad():pred=model(xx).numpy()
    path=MODELS/label
    path.mkdir(exist_ok=False)
    with (path/'nav.bin').open('wb') as fh:
        fh.write(struct.pack('>IIII',0x53454131,INPUTS,WIDTH,4))
        for p in model.parameters():fh.write(p.detach().numpy().astype('>f4').tobytes())
    torch.save(model.state_dict(),path/'state.pt')
    stats=dict(train=evaluate(x[m],y[m],pred[m]),out_of_family=evaluate(x[m],y[m],loo[m]),
               dev=evaluate(x[~m],y[~m],pred[~m]),train_groups=sorted(map(int,set(g[m]))),
               dev_groups=sorted(map(int,set(g[~m]))),modes=MODES,bits=BITS,seed=42613,weights=sha(path/'nav.bin'),
               inputs={n:sha(ARENA/n/'report.json')for n in ['sea_home','sea_homevariants','sea_basins','sea_experts']})
    save(path/'metrics.json',stats)
    print(stats['out_of_family'],stats['dev'])


if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('label')
    train(a.parse_args().label)
