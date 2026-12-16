"""Learn to schedule optional economic projects. Train with frozen demonstration rolls or fresh matched PPO batches."""
import argparse
from collections import Counter
import copy
import hashlib
import json
import math
from pathlib import Path
import struct
import time
import numpy as np
from .forecast import Model as Forecast
from .train import load,save,sha
from .fieldstats import ARENA, TYPES, load_batch, log, frames, events, tag, SCORE
import torch
from torch import nn
import torch.nn.functional as F

K=17
D,H=101,48
EXPERTS=['contest','cover','builder+help','screen+scout']
ROLES=[0,1,2,3,4,9,12,13,16]
WEIGHTS=ARENA/'weights'


def roles(indices):return sum(1<<k for k in indices)


def read_episode(name,r,scope):
    s=log(name,r)
    obs=frames(s)
    n=len(obs)
    x=np.zeros((n,D),np.float32)
    a=np.zeros(n,np.int64)
    offered=np.zeros(n,np.int32)
    offered[:]=1
    probs=np.zeros(n,np.float32)
    v=np.zeros_like(probs)
    targets=np.zeros((n,19),np.float32)
    pol=False
    for i,(t,state,prev) in enumerate(obs):
        if t!=25+150*i:raise ValueError('Time contract')
        x[i,:65]=state+[min(2,p) for p in prev]
    for line in s.splitlines():
        if line.startswith('F_OPTIONS '):
            t,b,pick=map(int,line.split()[1:])
            i=(t-25)//150
            if b&(1<<pick)==0:raise ValueError('Invalid control proposal')
            offered[i]=b & scope
            a[i]=pick
        if line.startswith('F_NET '):
            t,pred=json.loads(line[6:])
            targets[(t-25)//150]=pred
        if line.startswith('F_POLICY '):
            t,b,pick,lp,value=json.loads(line[9:])
            i=(t-25)//150
            # F_POLICY is printed before F_OPTIONS.
            probs[i]=lp;v[i]=value
            if b&scope!=b or b&(1<<pick)==0:raise ValueError('Unsupported stored mask')
            pol=True
    if pol:
        policies=[json.loads(t[9:]) for t in s.splitlines() if t.startswith('F_POLICY ')]
        if len(policies)!=n:raise ValueError('Missing policy events')
        for i,(t,b,pick,lp,value) in enumerate(policies):
            if t!=obs[i][0] or pick!=a[i] or b!=offered[i]:raise ValueError('Decision mismatch')
    result=np.zeros(n,np.int64)
    for t,k,actor,accepted in events(s):
        i=(t-50)//150
        if i<0 or t!=obs[i][0]+25 or a[i]!=k or result[i]!=0:raise ValueError('Invalid receipt')
        result[i]=1 if accepted else -1
    for i in np.nonzero(a)[0]:
        if not result[i] and obs[i][0]+25<r['ticks']:raise ValueError('Missing receipt')
    for k in range(K):x[:,65+k]=(offered>>k)&1
    if not np.isfinite(x).all() or not np.isfinite(probs).all() or not np.isfinite(v).all():
        raise ValueError('Non-finite input')
    return dict(x=x,a=a,lp=probs,value=v,selected=result,actor=pol,match=r,java=targets)


def demonstrated(name,split,scope):
    ref={tag(r):r for r in load_batch('foundation')[1] if r['verified']}
    rows=[]
    for r in load_batch(name)[1]:
        if not r['verified'] or r['split']!=split or r['arm'] not in EXPERTS or tag(r) not in ref:continue
        e=read_episode(name,r,scope)
        base=ref[tag(r)]
        e['delta']=SCORE[r['outcome']]-SCORE[base['outcome']]
        rows.append(e)
    return rows


def traces(name,prior,phase):
    plan,rows=load_batch(name)
    source=WEIGHTS/prior
    spec=load(source/'metrics.json')
    result=[]
    for r in rows:
        if not r['verified']:continue
        flags=r['arm'].split('+')
        match=[k for k in flags if k.startswith(('net','ppo')) and plan['models'].get(k)==spec['weights']]
        if not match:continue
        if phase=='ppo' and (r['split']!='train' or not match[0].startswith('ppo')):
            raise ValueError('Out of distribution batch')
        if plan['models']['look0']!=spec['forecast']:
            raise ValueError('Different predictive model')
        e=read_episode(name,r,spec['scope'])
        if not e['actor']:raise ValueError('No decisions')
        result.append(e)
    if not result:raise ValueError('No compatible trajectories')
    return result


class Policy(nn.Module):
    def __init__(self,gru):
        super().__init__()
        self.gru=gru
        self.body=nn.GRU(D,H,batch_first=True) if gru else nn.Linear(D,H)
        self.head=nn.Linear(H,K+1)
        with torch.no_grad():
            self.head.weight[-1].zero_()
            self.head.bias[-1].zero_()

    def forward(self,x):
        h=self.body(x)[0] if self.gru else self.body(x).tanh()
        out=self.head(h)
        return out[:,:,:K].masked_fill(x[:,:,65:82]<.5,-1e9),out[:,:,K]

    def export(self,file,scope):
        with file.open('wb') as f:
            f.write(struct.pack('>IIIII',0x43544932,D,int(self.gru),H,scope))
            for w in self.parameters():f.write(w.detach().cpu().numpy().astype('>f4').tobytes())


class Trajectories:
    def __init__(self,es,device,bc=False):
        if not es:raise ValueError('Empty batch')
        self.n=len(es)
        for key in ('x','a','lp','value','selected','java'):
            setattr(self,key,nn.utils.rnn.pad_sequence([torch.from_numpy(e[key]) for e in es],batch_first=True).to(device))
        self.real=self.x[:,:,65]>.5
        self.x[:,:,65]=1.
        self.free=(self.x[:,:,66:82].sum(2)>0)&self.real
        path=WEIGHTS/'look0'
        forecast=Forecast(False).to(device)
        forecast.load_state_dict(torch.load(path/'checkpoint.pt',weights_only=True,map_location=device)['network'])
        forecast.eval()
        with torch.no_grad():
            self.x[:,:,82:]=forecast(self.x[:,:,:65]).sigmoid()
        self.stats=dict(games=self.n,steps=int(self.real.sum()),choices=int(self.free.sum()),
                        requested=int((self.a>0).sum()),failed=int((self.selected<0).sum()),
                        orders=int((self.selected==1).sum()),outcomes=dict(Counter(e['match']['outcome'] for e in es)))
        if bc:
            # Whole paired policy packages supply a noisy preference, never an individual causal effect.
            # Failed branches do not become positive demonstrations, even when the player won.
            self.valid=self.free & ((self.a==0)|(self.selected==1))
            gains=torch.tensor([e['delta'] for e in es],device=device,dtype=torch.float32).unsqueeze(1)
            self.weights=torch.where(self.a==0,1.,torch.exp(gains*1.35))
            self.weights=self.weights*(self.a==0).logical_or(self.selected==1)
            # Repeated holds from otherwise identical demonstrations count once per unique prefix.
            seen=Counter();tokens=[]
            for e in es:
                prev=b''; keys=[]
                for row in e['x']:
                    prev=hashlib.sha256(prev+row[:82].tobytes()).digest()
                    keys.append(prev);seen[prev]+=1
                tokens.append(keys)
            dedup=np.zeros(tuple(self.a.shape),np.float32)
            for j,arr in enumerate(tokens):dedup[j,:len(arr)]=[1/seen[k] for k in arr]
            self.weights*=torch.as_tensor(dedup,device=device)
            self.stats['unique_prefixes']=len(seen)
        else:
            reward=torch.tensor([2*SCORE[e['match']['outcome']]-1 for e in es],device=device,dtype=torch.float32)
            self.rewards=reward
            vals=self.value.cpu().numpy()
            advantages=np.zeros(vals.shape,np.float32)
            for i,e in enumerate(es):
                t=len(e['x']);carry=0
                for j in reversed(range(t)):
                    after=2*SCORE[e['match']['outcome']]-1 if j==t-1 else vals[i,j+1]
                    carry=after-vals[i,j]+.97*carry
                    advantages[i,j]=carry
            self.adv=torch.as_tensor(advantages,device=device)
            self.target=self.adv+self.value
            self.stats['terminal_total']=float(reward.sum())


@torch.no_grad()
def parity(net,b):
    y,v=net(b.x)
    lp=y.log_softmax(-1).gather(-1,b.a.unsqueeze(2)).squeeze(-1)
    err=[float(i.abs().max()) for i in [(b.x[:,:,82:]-b.java)[b.real],(b.lp-lp)[b.real],(v-b.value)[b.real]]]
    if max(err)>.00025:raise ValueError(('Replay parity failed',err))
    return dict(forecast=err[0],action=err[1],value=err[2],greedy=int(((y.argmax(-1)==b.a)&b.free).sum()))


def fit(net,b,dev,mult):
    opt=torch.optim.AdamW(net.parameters(),lr=.007)
    best=math.inf
    log=[]
    def objective(dataset):
        logits,_=net(dataset.x)
        picked=dataset.valid
        loss=F.cross_entropy(logits[picked],dataset.a[picked],reduction='none')
        weight=dataset.weights[picked]*torch.where(dataset.a[picked]>0,mult,1.)
        return (weight*loss).sum()/weight.sum()
    for step in range(1,161):
        opt.zero_grad(set_to_none=True)
        loss=objective(b)
        loss.backward()
        nn.utils.clip_grad_norm_(net.parameters(),.8,error_if_nonfinite=True)
        opt.step()
        if step%5==0:
            with torch.no_grad():
                test=float(objective(dev))
                log.append([step,float(loss.detach()),test])
                if test<best:
                    best=test
                    snap=copy.deepcopy(net.state_dict()),copy.deepcopy(opt.state_dict()),step
    net.load_state_dict(snap[0])
    with torch.no_grad():
        choices=net(dev.x)[0][dev.free].argmax(-1)
        dist=dict(zip(TYPES,choices.bincount(minlength=K).tolist()))
    return snap[1],dict(epoch=snap[2],loss_history=log,development=dev.stats,greedy=dist)


def ppo(net,b,ckpt):
    if b.stats['choices']<4096:raise ValueError('Not enough actionable steps')
    match=parity(net,b)
    opt=torch.optim.Adam(net.parameters(),lr=.0003)
    if ckpt['phase']=='ppo':opt.load_state_dict(ckpt['optimizer'])
    a=b.adv[b.free]
    a=(a-a.mean())/(a.std()+1.e-7)
    history=[]
    for step in range(4):
        logits,v=net(b.x)
        logp=logits[b.free].log_softmax(-1)
        ratio=(logp.gather(1,b.a[b.free][:,None]).flatten()-b.lp[b.free]).exp()
        entropy=-(logp*logp.exp()).sum(-1).mean()
        policy=-torch.minimum(a*ratio,a*ratio.clamp(.8,1.2)).mean()
        critic=F.mse_loss(v[b.real],b.target[b.real])
        loss=policy+.5*critic-.01*entropy
        opt.zero_grad(set_to_none=True)
        loss.backward()
        grad=nn.utils.clip_grad_norm_(net.parameters(),.5,error_if_nonfinite=True)
        opt.step()
        with torch.no_grad():
            new=net(b.x)[0][b.free].log_softmax(-1)
            d=new.gather(1,b.a[b.free][:,None]).flatten()-b.lp[b.free]
            history.append(dict(policy=float(policy.detach()),value=float(critic.detach()),entropy=float(entropy.detach()),
                                clip=float(((d.exp()-1).abs()>.2).float().mean()),grad=float(grad),kl=float((d.exp()-1-d).mean())))
            if history[-1]['kl']>.015:break
    return opt.state_dict(),dict(epochs=history,parity=match)


def train(args):
    device='cuda' if torch.cuda.is_available() else 'cpu'
    torch.manual_seed(18861)
    np.random.seed(18861)
    torch.backends.cuda.matmul.allow_tf32=False
    torch.backends.cudnn.allow_tf32=False
    torch.backends.cudnn.deterministic=True
    start=time.monotonic()
    target=WEIGHTS/args.name
    if args.phase!='verify' and target.exists():raise FileExistsError(target)
    if args.phase in ('m0','m1'):
        scope=roles(ROLES)
        b=Trajectories(demonstrated(args.data,'train',scope),device,True)
        dev=Trajectories(demonstrated('offers_dev','dev',scope),device,True)
        model=Policy(args.phase=='m1').to(device)
        opt,m=fit(model,b,dev,args.cost)
    else:
        prior=args.name if args.phase=='verify' else args.prior
        prev=torch.load(WEIGHTS/prior/'policy.pt',weights_only=True,map_location=device)
        scope=prev['scope']
        model=Policy(prev['gru']).to(device)
        model.load_state_dict(prev['network'])
        b=Trajectories(traces(args.data,prior,args.phase),device)
        if args.phase=='verify':
            print(b.stats,parity(model,b));return
        if prev['phase']=='ppo' and prev['engine']!=load(ARENA/args.data/'plan.json')['engine']:
            raise ValueError('Mixed rollout engines')
        opt,m=ppo(model,b,prev)
    target.mkdir()
    model.export(target/'actor.bin',scope)
    meta=dict(**vars(args),schema=2,scope=scope,gru=model.gru,seed=18861,device=device,
              engine=load(ARENA/args.data/'plan.json')['engine'],forecast=sha(WEIGHTS/'look0/forecast.bin'),
              input_sha=sha(ARENA/args.data/'report.json'),trainer=sha(Path(__file__)),weights=sha(target/'actor.bin'))
    torch.save(dict(**meta,network=model.state_dict(),optimizer=opt,rng=torch.get_rng_state()),target/'policy.pt')
    save(target/'metrics.json',dict(**meta,**m,training=b.stats,elapsed=time.monotonic()-start))
    print(args.name,b.stats,{k:v for k,v in m.items() if k not in ('loss_history','development')})


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('phase',choices=['m0','m1','ppo','verify'])
    p.add_argument('data')
    p.add_argument('name')
    p.add_argument('--cost',type=float,default=3.)
    p.add_argument('--prior')
    train(p.parse_args())
