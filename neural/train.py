"""M0 expansion ranking. The only valid actions are the rows of each logged event."""
import argparse
import copy
import hashlib
import json
import os
from pathlib import Path
import random
import struct
import time
import numpy as np
os.environ.setdefault("CUBLAS_WORKSPACE_CONFIG",":4096:8")
import torch
from torch import nn
from torch.nn import functional as F

ROOT=Path(__file__).resolve().parents[1]/'runs/ct3'
DIM,HIDDEN=30,64


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def load(path):
    return json.loads(path.read_bytes())


def save(path,data):
    path.write_text(json.dumps(data,indent=2,allow_nan=False),encoding='utf8')


def episodes(root, split, mode):
    plan=load(root/'plan.json')
    report=load(root/'report.json')
    if (sha(root/'plan.json')!=report['plan'] or plan['config']['mode']!=mode
        or plan['maps']!=load(Path(__file__).with_name('maps.json'))
        or len(report['rows'])!=len(plan['jobs'])):
        raise ValueError('Untrusted batch')
    episodes=[]
    for i,r in enumerate(report['rows']):
        job=plan['jobs'][i]
        if i!=r['index'] or r['map']!=job['map'] or plan['maps'][r['map']]['split']!=r['split']:
            raise ValueError('Wrong map partition')
        if r['split']!=split or not r['replay_ok']:
            continue
        file=root/f'match-{i:04d}'/'events.json'
        if sha(file)!=r['events_sha']:
            raise ValueError('Event checksum')
        events=load(file)
        # First dispatch controlled by the classic opening. Forced actions are not policy samples.
        episodes.append((r,[e for e in events[1:] if len(e[-1])>1]))
    return episodes


def demonstrations(games, seen):
    examples=[]
    accepted=0
    for r,events in games:
        for e in events:
            if not e[4]:
                continue
            accepted+=1
            # Ignore actor IDs, enumeration order and match identity when removing repeats.
            key=tuple(sorted(tuple(a[4]) for a in e[-1]))
            if key not in seen:
                examples.append(e)
                seen.add(key)
    print('games, route accepted, unique',len(games),accepted,len(examples),flush=True)
    return examples


class Batch:
    def __init__(self,events,device):
        lengths=[len(e[-1]) for e in events]
        if not lengths or min(lengths)<2:
            raise ValueError('No free decisions')
        self.n=len(lengths)
        self.x=torch.tensor([a[4] for e in events for a in e[-1]],device=device,dtype=torch.float32)
        self.java=torch.tensor([a[3] for e in events for a in e[-1]],device=device)
        self.count=torch.tensor(lengths,device=device)
        j=torch.arange(max(lengths),device=device)[None,:]
        self.pad=j>=self.count[:,None]
        self.index=((self.count.cumsum(0)-self.count)[:,None]+j).masked_fill(self.pad,0)
        self.label=torch.tensor([e[2] for e in events],device=device)
        self.pick=torch.tensor([e[3] for e in events],device=device)
        self.old=torch.tensor([e[5] for e in events],device=device)
        self.state=torch.tensor(np.asarray([np.mean([a[4] for a in e[-1]],axis=0)
                                            for e in events],np.float32),device=device)

    def mask(self,flat):
        return flat[self.index].masked_fill(self.pad,-1e9)


class Net(nn.Module):
    def __init__(self):
        super().__init__()
        self.actor=nn.Sequential(nn.Linear(DIM,HIDDEN),nn.Tanh(),nn.Linear(HIDDEN,1,bias=False))
        self.critic=nn.Sequential(nn.Linear(DIM,32),nn.Tanh(),nn.Linear(32,1),nn.Tanh())
        nn.init.zeros_(self.critic[2].weight)
        nn.init.zeros_(self.critic[2].bias)

    def logits(self,b):
        return b.mask(self.actor(b.x).flatten())


@torch.no_grad()
def metrics(model,b):
    logits=model.logits(b)
    return dict(n=b.n,loss=F.cross_entropy(logits,b.label).item(),
                accuracy=(logits.argmax(1)==b.label).float().mean().item(),
                nearest=(b.mask(-b.x[:,0]).argmax(1)==b.label).float().mean().item(),
                uniform=(1/b.count).mean().item(),candidates=len(b.x))


def export(model,path):
    with path.open('wb') as f:
        f.write(struct.pack('>III',0x43543301,DIM,HIDDEN))
        for layer in model.actor.parameters():
            f.write(layer.detach().cpu().numpy().astype('>f4').tobytes())


def clone(model,root,device):
    seen=set()
    train=Batch(demonstrations(episodes(root,'train','shadow'),seen),device)
    dev=Batch(demonstrations(episodes(root,'dev','shadow'),seen),device)
    optimizer=torch.optim.AdamW(model.actor.parameters(),lr=.025,weight_decay=.001)
    history=[]
    best=float('inf')
    for step in range(1,601):
        optimizer.zero_grad(set_to_none=True)
        loss=F.cross_entropy(model.logits(train),train.label)
        loss.backward()
        nn.utils.clip_grad_norm_(model.actor.parameters(),2,error_if_nonfinite=True)
        optimizer.step()
        if step%20==0:
            result=metrics(model,dev)
            history.append(dict(step=step,**result))
            if result['loss']<best:
                best=result['loss']
                snapshot=copy.deepcopy(model.state_dict()),copy.deepcopy(optimizer.state_dict()),step
    model.load_state_dict(snapshot[0])
    return snapshot[1],dict(step=snapshot[2],train=metrics(model,train),dev=metrics(model,dev),history=history)


@torch.no_grad()
def parity(model,b):
    logits=model.logits(b)
    diff=(model.actor(b.x).flatten()-b.java).abs().max().item()
    lp=logits.log_softmax(1).gather(1,b.pick[:,None]).flatten()
    gap=(lp-b.old).abs().max().item()
    if not diff<.0002 or not gap<.0002:
        raise ValueError(('Policy mismatch',diff,gap))
    return dict(logit_max=diff,logprob_max=gap,
                top1=(logits.argmax(1)==b.mask(b.java).argmax(1)).float().mean().item())


def ppo(model,root,device,prior):
    plan=load(root/'plan.json')
    if (plan['config']['split']!='train' or plan['models']['actor']!=prior['weights']
         or plan['engine']!=prior['engine']):
        raise ValueError('Mixed or stale rollouts')
    games=episodes(root,'train','sample')
    events=[e for _,es in games for e in es]
    b=Batch(events,device)
    match=parity(model,b)
    rewards={'win':1,'loss':-1,'draw':0,'timeout':0}
    with torch.no_grad():
        v=model.critic(b.state).flatten()
        values=v.cpu().tolist()
        adv=np.zeros(b.n,dtype=np.float32)
        i=0
        for r,es in games:
            end=i+len(es)
            carry=0.
            for j in reversed(range(i,end)):
                nxt=rewards[r['outcome']] if j==end-1 else values[j+1]
                carry=nxt-values[j]+.97*carry
                adv[j]=carry
            i=end
        a=torch.tensor(adv,device=device)
        target=v+a
        a=(a-a.mean())/(a.std()+1e-7)
    optimizer=torch.optim.Adam(model.parameters(),lr=.0003)
    if prior['kind']=='ppo':
        optimizer.load_state_dict(prior['optimizer'])
    history=[]
    for epoch in range(4):
        l=model.logits(b).log_softmax(1)
        logratio=l.gather(1,b.pick[:,None]).flatten()-b.old
        ratio=logratio.exp()
        policy=-torch.minimum(a*ratio,a*ratio.clamp(.8,1.2)).mean()
        value=F.mse_loss(model.critic(b.state).flatten(),target)
        entropy=-(l.exp()*l).sum(1).mean()
        loss=policy+.5*value-.01*entropy
        optimizer.zero_grad(set_to_none=True)
        loss.backward()
        norm=nn.utils.clip_grad_norm_(model.parameters(),.5,error_if_nonfinite=True)
        optimizer.step()
        with torch.no_grad():
            d=model.logits(b).log_softmax(1).gather(1,b.pick[:,None]).flatten()-b.old
            history.append(dict(epoch=epoch+1,policy=policy.item(),value=value.item(),entropy=entropy.item(),
                     grad=norm.item(),kl=(d.exp()-1-d).mean().item(),clip=((d.exp()-1).abs()>.2).float().mean().item()))
            if history[-1]['kl']>.015:
                break
    return optimizer.state_dict(),dict(n=b.n,games=len(games),invalid_routes=sum(not e[4] for e in events),
                                       parity=match,history=history,teacher_agreement=metrics(model,b))


def main():
    p=argparse.ArgumentParser()
    p.add_argument('kind',choices=['bc','ppo'])
    p.add_argument('source')
    p.add_argument('name')
    p.add_argument('--prior')
    args=p.parse_args()
    seed=17021
    torch.manual_seed(seed)
    np.random.seed(seed)
    random.seed(seed)
    torch.use_deterministic_algorithms(True)
    torch.backends.cuda.matmul.allow_tf32=False
    device='cuda' if torch.cuda.is_available() else 'cpu'
    model=Net().to(device)
    root=ROOT/args.source
    out=ROOT/args.name
    if out.exists():
        raise FileExistsError(out)
    started=time.perf_counter()
    if args.kind=='bc':
        optimizer,report=clone(model,root,device)
    else:
        prior=torch.load(ROOT/args.prior/'model.pt',map_location=device,weights_only=True)
        model.load_state_dict(prior['model'])
        optimizer,report=ppo(model,root,device,prior)
    out.mkdir()
    export(model,out/'actor.bin')
    info=dict(**vars(args),seed=seed,weights=sha(out/'actor.bin'),engine=load(root/'plan.json')['engine'],
              training_data=sha(root/'report.json'),trainer=sha(Path(__file__)))
    torch.save(dict(**info,model=model.state_dict(),optimizer=optimizer),out/'model.pt')
    report.update(info,device=torch.cuda.get_device_name() if device=='cuda' else device,
                  torch=str(torch.__version__),elapsed=time.perf_counter()-started,
                  peak_bytes=torch.cuda.max_memory_allocated() if device=='cuda' else 0)
    save(out/'metrics.json',report)
    print({k:v for k,v in report.items() if k!='history'},flush=True)


if __name__=='__main__':
    main()
