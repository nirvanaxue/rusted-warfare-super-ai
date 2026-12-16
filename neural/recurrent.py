"""Fixed-clock budget actor. M0 and M1 see identical features and legal actions."""
import argparse
import copy
import collections
import hashlib
import json
import math
import os
import struct
import time
from pathlib import Path
import numpy as np
from .train import ROOT,load,save,sha
import torch
from torch import nn
from torch.nn import functional as F

D,N,H=34,10,48
ACTIONS=['hold','builder','interceptor','light','heavy','jet','mine2','mine3','hangar2','aa2']


def games(name,split,mode,require_direct=False):
    root=ROOT/name
    p=load(root/'plan.json')
    report=load(root/'report.json')
    if (sha(root/'plan.json')!=report['plan'] or p['maps']!=load(Path(__file__).with_name('maps.json'))
        or p['config']['budget']!=mode or len(p['jobs'])!=len(report['rows'])):
        raise ValueError('batch mismatch')
    result=[]
    for i,r in enumerate(report['rows']):
        if r['index']!=i or p['jobs'][i]['map']!=r['map'] or p['maps'][r['map']]['split']!=r['split']:
            raise ValueError('split leakage')
        if not r['replay_ok'] or r['split']!=split or require_direct and not r['direct_factors']:
            continue
        source=root/f'match-{i:04d}'/'budget.json'
        if sha(source)!=r['budget_sha']: raise ValueError('changed events')
        data=load(source)
        es=data['steps']
        commits={t:(a,s) for team,t,d,a,s in data['commits'] if d==t+25 and team==es[0][0]}
        for j,e in enumerate(es):
            seat,t,x,m,ids,y,a,lp,v,control=e[:10]
            if (t!=25+j*150 or not m[y] or not m[a] or len(x)!=D or len(m)!=N or not m[0]
                or not all(math.isfinite(f) for f in x+[lp,v])):
                raise ValueError('bad event')
            if control and t+25<r['ticks'] and (t not in commits or commits[t][0]!=a):
                raise ValueError(('commit mismatch',i,t))
        result.append((r,data))
    if not result: raise ValueError('empty split')
    return result


class Batch:
    def __init__(self,rows,device,unique=False,seen=None):
        seen=set() if seen is None else seen
        b,t=len(rows),max(len(g['steps']) for r,g in rows)
        x=np.zeros((b,t,D+N),np.float32)
        x[:,:,D]=1
        y=np.zeros((b,t),np.int64)
        a=np.zeros_like(y)
        old=np.zeros((b,t),np.float32)
        value=np.zeros_like(old)
        real=np.zeros_like(y,dtype=bool)
        valid=real.copy()
        ret=np.zeros_like(old)
        adv=np.zeros_like(old)
        counts=collections.Counter()
        drops=0
        for i,(r,data) in enumerate(rows):
            es=data['steps']
            miss={m[1] for m in data['misses']}
            previous=b''
            reward={'win':1,'loss':-1,'timeout':0,'draw':0}[r['outcome']]
            for j,e in enumerate(es):
                _,tick,obs,mask,ids,label,pick,lp,v,control=e[:10]
                x[i,j]=obs+mask
                y[i,j],a[i,j],old[i,j],value[i,j]=label,pick,lp,v
                real[i,j]=True
                token=hashlib.sha256(previous+x[i,j].tobytes()).digest()
                previous=token
                if sum(mask)<2 or (unique and tick in miss): continue
                if unique and token in seen:
                    drops+=1
                    continue
                seen.add(token)
                valid[i,j]=True
                counts[ACTIONS[label]]+=1
            carry=0.
            for j in reversed(range(len(es))):
                nxt=reward if j+1==len(es) else value[i,j+1]
                carry=nxt-value[i,j]+.97*carry
                adv[i,j]=carry
                ret[i,j]=carry+value[i,j]
        self.stats=dict(games=b,steps=int(real.sum()),choices=int(valid.sum()),duplicate_prefixes=drops,
                        labels=dict(counts),terminal_reward=sum({'win':1,'loss':-1}.get(r['outcome'],0) for r,_ in rows))
        for name,data in dict(x=x,y=y,a=a,valid=valid,real=real,old=old,value=value,ret=ret,adv=adv).items():
            setattr(self,name,torch.as_tensor(data,device=device))
        self.mask=self.x[:,:,D:].bool()


class Actor(nn.Module):
    def __init__(self,recurrent):
        super().__init__()
        self.recurrent=recurrent
        self.body=nn.GRU(D+N,H,batch_first=True) if recurrent else nn.Linear(D+N,H)
        self.head=nn.Linear(H,N+1)
        with torch.no_grad():
            self.head.weight[-1].zero_()
            self.head.bias[-1].zero_()

    def forward(self,x):
        h=self.body(x)[0] if self.recurrent else self.body(x).tanh()
        out=self.head(h)
        return out[...,:N].masked_fill(~x[...,D:].bool(),-1e9),out[...,N]

    def export(self,path):
        with path.open('wb') as f:
            f.write(struct.pack('>IIII',0x43544731,D+N,int(self.recurrent),H))
            for layer in self.parameters():
                f.write(layer.detach().cpu().numpy().astype('>f4').tobytes())


@torch.no_grad()
def scores(net,b):
    logits,v=net(b.x)
    l=logits[b.valid]
    y=b.y[b.valid]
    pick=l.argmax(-1)
    match=pick==y
    prob=l.softmax(-1)
    return dict(nll=F.cross_entropy(l,y).item(),accuracy=match.float().mean().item(),
                spent=int((pick!=0).sum()),paid_recall=match[y!=0].float().mean().item() if int(y.sum()) else None,
                brier=((prob-F.one_hot(y,N)).square().sum(-1)).mean().item(),
                by_action=torch.bincount(pick,minlength=N).tolist())


def imitate(net,b,dev):
    opt=torch.optim.AdamW(net.parameters(),lr=.006)
    best=1e6
    history=[]
    weights=torch.tensor([1.0]+[5.0]*(N-1),device=b.x.device)
    for k in range(180):
        logits,_=net(b.x)
        loss=F.cross_entropy(logits[b.valid],b.y[b.valid],weight=weights)
        opt.zero_grad(set_to_none=True)
        loss.backward()
        nn.utils.clip_grad_norm_(net.parameters(),1.,error_if_nonfinite=True)
        opt.step()
        if (k+1)%5==0:
            with torch.no_grad():
                l,_=net(dev.x)
                rank=F.cross_entropy(l[dev.valid],dev.y[dev.valid],weight=weights).item()
                history.append([k+1,loss.item(),rank])
                if rank<best:
                    best=rank
                    ckpt=copy.deepcopy(net.state_dict()),copy.deepcopy(opt.state_dict()),k+1
    net.load_state_dict(ckpt[0])
    return ckpt[1],dict(step=ckpt[2],history=history,train=scores(net,b),dev=scores(net,dev))


@torch.no_grad()
def verify(net,b):
    logits,v=net(b.x)
    lp=logits.log_softmax(-1).gather(-1,b.a.unsqueeze(-1)).squeeze(-1)
    p=(lp-b.old)[b.real].abs().max().item()
    d=(v-b.value)[b.real].abs().max().item()
    if not max(p,d)<.00025:
        raise ValueError(('policy, value mismatch',p,d))
    return dict(logp_max=p,value_max=d,greedy=int(((logits.argmax(-1)==b.a)&b.valid).sum()))


def reinforce(net,b,checkpoint):
    match=verify(net,b)
    opt=torch.optim.Adam(net.parameters(),lr=.0003)
    if checkpoint['phase']=='ppo':
        opt.load_state_dict(checkpoint['opt'])
    adv=b.adv[b.valid]
    adv=(adv-adv.mean())/(adv.std()+1e-6)
    history=[]
    for k in range(4):
        l,v=net(b.x)
        p=l[b.valid].log_softmax(-1)
        ratio=(p.gather(1,b.a[b.valid][:,None]).flatten()-b.old[b.valid]).exp()
        policy=-torch.minimum(adv*ratio,adv*ratio.clamp(.8,1.2)).mean()
        entropy=-(p*p.exp()).sum(-1).mean()
        value=F.mse_loss(v[b.real],b.ret[b.real])
        loss=policy+.5*value-.01*entropy
        opt.zero_grad(set_to_none=True)
        loss.backward()
        grad=nn.utils.clip_grad_norm_(net.parameters(),.5,error_if_nonfinite=True)
        opt.step()
        with torch.no_grad():
            fresh=net(b.x)[0][b.valid].log_softmax(-1)
            diff=fresh.gather(1,b.a[b.valid][:,None]).flatten()-b.old[b.valid]
            history.append(dict(epoch=k+1,grad=grad.item(),entropy=entropy.item(),value=value.item(),
                                policy=policy.item(),clip=((diff.exp()-1).abs()>.2).float().mean().item(),
                                kl=(diff.exp()-1-diff).mean().item()))
        if history[-1]['kl']>.015:
            break
    return opt.state_dict(),dict(history=history,parity=match,after=scores(net,b))


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('phase',choices=['m0','m1','ppo','verify'])
    parser.add_argument('source')
    parser.add_argument('name')
    parser.add_argument('--prior')
    parser.add_argument('--direct',action='store_true')
    args=parser.parse_args()
    torch.manual_seed(30717)
    np.random.seed(30717)
    torch.backends.cudnn.deterministic=True
    torch.backends.cuda.matmul.allow_tf32=False
    torch.backends.cudnn.allow_tf32=False
    device='cuda' if torch.cuda.is_available() else 'cpu'
    start=time.monotonic()
    plan=load(ROOT/args.source/'plan.json')
    out=ROOT/args.name
    if args.phase=='verify':
        ckpt=torch.load(out/'checkpoint.pt',weights_only=True,map_location=device)
        model=Actor(ckpt['recurrent']).to(device)
        model.load_state_dict(ckpt['net'])
        b=Batch(games(args.source,plan['config']['split'],plan['config']['budget']),device)
        print(b.stats,verify(model,b))
        return
    if out.exists():raise FileExistsError(out)
    if args.phase in ('m0','m1'):
        seen=set()
        b=Batch(games(args.source,'train','shadow',args.direct),device,True,seen)
        dev=Batch(games(args.source,'dev','shadow',args.direct),device,True,seen)
        model=Actor(args.phase=='m1').to(device)
        opt,stats=imitate(model,b,dev)
        stats['dev_batch']=dev.stats
    else:
        prior=torch.load(ROOT/args.prior/'checkpoint.pt',weights_only=True,map_location=device)
        if (plan['config']['split']!='train' or plan['models']['actor']!=prior['actor']
                or plan['engine']!=prior['engine'] or prior['recurrent'] is not True):
            raise ValueError('Stale or ineligible batch')
        b=Batch(games(args.source,'train','sample',True),device)
        if b.stats['choices']<4096:raise ValueError('Undersized PPO batch')
        model=Actor(prior['recurrent']).to(device)
        model.load_state_dict(prior['net'])
        opt,stats=reinforce(model,b,prior)
    out.mkdir()
    model.export(out/'actor.bin')
    meta=dict(**vars(args),recurrent=model.recurrent,actor=sha(out/'actor.bin'),engine=plan['engine'],
              data=sha(ROOT/args.source/'report.json'),trainer=sha(Path(__file__)),seed=30717)
    torch.save(dict(**meta,net=model.state_dict(),opt=opt,rng=torch.get_rng_state()),out/'checkpoint.pt')
    stats.update(meta,batch=b.stats,elapsed=time.monotonic()-start,device=device,
                 peak_bytes=torch.cuda.max_memory_allocated() if device=='cuda' else 0)
    save(out/'metrics.json',stats)
    print({k:v for k,v in stats.items() if k not in ('history','trainer','data','engine','actor')},flush=True)


if __name__=='__main__':
    main()
