"""Predict a vector of real orders in the next six 25-frame callbacks, including simultaneous purchases."""
import argparse
import hashlib
import math
import os
from pathlib import Path
import struct
import time
from .train import load, save, sha
from .fieldstats import ARENA, TYPES, load_batch, log, frames, orders
import torch
from torch import nn
import torch.nn.functional as F
import numpy as np

STATE=48
K=len(TYPES)
D=STATE+K
H=64
OUT=K+2


def dataset(root,part,unique,opponent=None):
    p,rows=load_batch(root)
    result=[]
    skips=0
    for r in rows:
        if r['split']!=part or not r['verified'] or opponent and r['opp']!=opponent:continue
        if r['arm']!='plain':raise ValueError('Use raw teacher games')
        s=log(root,r)
        obs=frames(s)
        x=np.array([state+[min(2,q) for q in prev] for _,state,prev in obs],dtype=np.float32)
        y=np.zeros((len(obs),OUT),np.float32)
        for tick,k,*rest in orders(s):
            if tick<=25:continue
            j=(tick-50)//150
            if not obs[j][0]<tick<=obs[j][0]+150:raise ValueError('Bad label')
            y[j,k]=1
        # Two auxiliary signals available in our team's own future. Censored at game end.
        for j in range(len(x)-36):
            y[j,K]=float(x[j+36,6]>x[j,6]+.01)
            y[j,K+1]=float(x[j+36,6]<x[j,6]-.01 or x[j+36,3]<x[j,3]-.03)
        mask=np.ones_like(y,bool)
        mask[-36:,K:]=False
        mask[-1,:]=False
        prev=b''
        for j,(t,state,prior) in enumerate(obs):
            if t!=25+150*j:raise ValueError('Bad observation cadence')
            h=hashlib.sha256(prev+x[j].tobytes()).digest()
            if h in unique:
                mask[j,:]=False
                skips+=1
            unique.add(h)
            prev=h
        if mask.any():result.append((x,y,mask))
    if not result:raise ValueError('No records')
    return result,skips


class Set:
    def __init__(self,raw,skips,device):
        self.x,self.y,self.valid=[nn.utils.rnn.pad_sequence([torch.from_numpy(t[i]) for t in raw],
                                                batch_first=True).to(device) for i in range(3)]
        self.stats=dict(games=len(raw),valid=int(self.valid[:,:,0].sum()),repeated=skips,
                        targets=(self.y*self.valid).sum((0,1)).int().tolist())
        if not torch.isfinite(self.x).all():raise ValueError('Bad feature')


class Model(nn.Module):
    def __init__(self,gru):
        super().__init__()
        self.gru=gru
        self.body=nn.GRU(D,H,batch_first=True) if gru else nn.Linear(D,H)
        self.head=nn.Linear(H,OUT)

    def forward(self,x):
        return self.head(self.body(x)[0] if self.gru else self.body(x).tanh())

    def export(self,file):
        with file.open('wb') as f:
            f.write(struct.pack('>IIII',0x43544631,D,int(self.gru),H))
            for w in self.parameters():f.write(w.detach().cpu().numpy().astype('>f4').tobytes())


@torch.no_grad()
def quality(net,b):
    scores=net(b.x)
    valid=b.valid
    probabilities=scores.sigmoid()
    metrics={}
    for j,k in enumerate((*TYPES,'growth90','loss90')):
        pi=probabilities[:,:,j][valid[:,:,j]]
        yi=b.y[:,:,j][valid[:,:,j]]
        n=int(yi.sum())
        ordered=yi[pi.argsort(descending=True)]
        prec=ordered.cumsum(0)/torch.arange(1,len(pi)+1,device=pi.device)
        ap=float((prec*ordered).sum()/max(1,n))
        metrics[k]=dict(positive=n,frequency=float(yi.mean()),ap=ap,
                        brier=float((pi-yi).square().mean()),at01=int((pi>=.1).sum()),
                        recall01=float(yi[pi>=.1].sum()/max(1,n)))
    return metrics


def fit(root,part,arch,name):
    torch.manual_seed(47012); np.random.seed(47012)
    torch.backends.cudnn.deterministic=True
    torch.backends.cudnn.allow_tf32=False
    torch.backends.cuda.matmul.allow_tf32=False
    gpu='cuda' if torch.cuda.is_available() else 'cpu'
    start=time.monotonic()
    target=ARENA/'weights'/name
    if target.exists():raise FileExistsError(target)
    seen=set()
    b=Set(*dataset(root,'train',seen,part),gpu)
    dev=Set(*dataset(root,'dev',seen,part),gpu)
    net=Model(arch=='gru').to(gpu)
    opt=torch.optim.AdamW(net.parameters(),lr=.008,weight_decay=.001)
    freq=(b.y*b.valid).sum((0,1))/b.valid.sum((0,1)).clamp(min=1)
    balance=(1/freq.clamp(min=.002)).sqrt().clamp(max=14)
    balance/=balance.mean()
    boost=((1-freq)/freq.clamp(min=.002)).sqrt().clamp(min=1,max=8)
    # Oversample positives in logit space while exporting ordinary posterior probabilities.
    correction=boost.log()
    def loss(data):
        pred=net(data.x)
        err=F.binary_cross_entropy_with_logits(pred+correction,data.y,pos_weight=boost,reduction='none')
        return ((err*data.valid).sum((0,1))/data.valid.sum((0,1)).clamp(min=1)*balance).mean()
    history=[]
    best=math.inf
    import copy
    for epoch in range(1,241):
        opt.zero_grad(set_to_none=True)
        l=loss(b);l.backward()
        nn.utils.clip_grad_norm_(net.parameters(),1,error_if_nonfinite=True)
        opt.step()
        if epoch%5==0:
            with torch.no_grad(): v=float(loss(dev))
            history.append([epoch,float(l.detach()),v])
            if v<best:
                best=v
                ckpt=copy.deepcopy(net.state_dict()),copy.deepcopy(opt.state_dict()),epoch
    net.load_state_dict(ckpt[0])
    target.mkdir(parents=True)
    net.export(target/'forecast.bin')
    m=dict(schema=1,arch=arch,seed=47012,source=root,opponent=part,report=sha(ARENA/root/'report.json'),
           train=b.stats,development=dev.stats,device=gpu,epoch=ckpt[-1],dev_metrics=quality(net,dev),history=history,
           seconds=time.monotonic()-start,weights=sha(target/'forecast.bin'),code=sha(Path(__file__)))
    save(target/'metrics.json',m)
    torch.save(dict(network=ckpt[0],optimizer=ckpt[1],rng=torch.get_rng_state(),metadata=m),target/'checkpoint.pt')
    print(name,b.stats,dev.stats,'epoch',m['epoch'],'secs',round(m['seconds'],2))
    print('dev AP', {k:round(s['ap'],3) for k,s in m['dev_metrics'].items()})


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('batch')
    p.add_argument('name')
    p.add_argument('--architecture',choices=['mlp','gru'],required=True)
    p.add_argument('--opponent')
    a=p.parse_args()
    fit(a.batch,a.opponent,a.architecture,a.name)
