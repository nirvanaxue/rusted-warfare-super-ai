"""Predict the next minute using only one seat's observations. Future damage is a label, never a live input."""
import argparse
import copy
import hashlib
import struct
import time
import numpy as np
import torch
from torch import nn
from torch.nn import functional as F
from .activity import pulses
from .fieldstats import ARENA,load_batch,log,frames
from .train import load,save,sha

NAMES=['raid','economic_loss','no_outward_pressure','short_force']
H=32
D=70
W=12
NORMAL=[20,15,10,16,8,40000,8,6,6,4,10,10,6,14,8,2000,2000,5,4,3000,60000,8000]
LABELS=['army','strike','land','air','navy','power','mines','workers','towers','building','idle',
        'moving','outward','remote','orders','damage','dealt','hits','gone','travel','assets','cash']


def unpack(name,r):
    s=log(name,r)
    obs={e[0]:e[1] for e in frames(s)}
    series=pulses(s)[r['team']]
    x=[];y=[];test=[]
    for i,row in enumerate(series):
        tick=row['tick']
        if tick!=25+i*300:raise ValueError('Non-contiguous')
        f=obs[tick]+[min(4,max(0,row[k]/scale)) for k,scale in zip(LABELS,NORMAL)]
        x.append(f)
        # At least 60 seconds of future data, enough mobile strength or a defended perimeter.
        test.append(i>=18 and i+W<len(series) and (row['strike']>=2 or row['towers']>0))
        future=series[i+1:i+W+1]
        if not future:
            y.append([0]*len(NAMES));continue
        end=future[-1]
        threat=max(obs[q['tick']][23] for q in future)>0
        weaker=(end['mines']<row['mines'] or end['assets']<row['assets']-max(4000,.14*row['assets']))
        lack=(sum(q['outward']>=2 for q in future)<2 and sum(q['dealt'] for q in future)<300)
        thin=sum(q['strike']<2 for q in future)>=8
        y.append([threat,weaker,lack,thin])
    return np.asarray(x,'f'),np.asarray(y,'f'),np.asarray(test,bool)


class Batch:
    def __init__(self,task,split,device,seen):
        p,rows=load_batch(task)
        self.rows=[]
        data=[]
        for r in rows:
            if not r['verified'] or r['split']!=split:continue
            x,y,m=unpack(task,r)
            prefix=b''
            for i in range(len(x)):
                prefix=hashlib.sha256(prefix+x[i].tobytes()).digest()
                if prefix in seen:m[i]=False
                seen.add(prefix)
            data.append((x,y,m))
            self.rows.append(r)
        self.x,self.y,self.m=[nn.utils.rnn.pad_sequence([torch.from_numpy(t[k]) for t in data],batch_first=True).to(device)
                                  for k in (0,1,2)]
        self.stats=dict(games=len(data),observations=int(self.m.sum()),events=self.y[self.m].sum(0).long().tolist(),
                      source=task,sha=sha(ARENA/task/'report.json'))
        print(self.stats,flush=True)


class Predict(nn.Module):
    def __init__(self,gru):
        super().__init__()
        self.gru=gru
        self.cell=nn.GRU(D,H,batch_first=True) if gru else nn.Linear(D,H)
        self.head=nn.Linear(H,len(NAMES))

    def forward(self,x):
        return self.head(self.cell(x)[0] if self.gru else self.cell(x).tanh())

    def dump(self,file):
        with file.open('wb') as f:
            f.write(struct.pack('>IIII',0x43545031,D,int(self.gru),H))
            for p in self.parameters():f.write(p.detach().cpu().numpy().astype('>f4').tobytes())


@torch.no_grad()
def audit(net,b,rate):
    y=b.y[b.m];prob=net(b.x)[b.m].sigmoid()
    metrics={}
    for i,name in enumerate(NAMES):
        label=y[:,i];p=prob[:,i];ordered=label[p.argsort(descending=True)]
        prec=ordered.cumsum(0)/torch.arange(1,len(ordered)+1,device=y.device)
        ap=float((prec*ordered).sum()/ordered.sum().clamp(min=1))
        metrics[name]=dict(ap=ap,base_rate=float(label.mean()),brier=float((p-label).square().mean()),
                           constant_brier=float((rate[i]-label).square().mean()))
    return metrics


def main(args):
    device='cuda' if torch.cuda.is_available() else 'cpu'
    torch.manual_seed(51011)
    torch.backends.cuda.matmul.allow_tf32=False
    torch.backends.cudnn.allow_tf32=False
    torch.backends.cudnn.deterministic=True
    seen=set()
    train=Batch(args.train,'train',device,seen)
    dev=Batch(args.dev,'dev',device,seen)
    rate=train.y[train.m].mean(0).clamp(.02,.98)
    for kind in ['m0','m1']:
        t=time.perf_counter()
        dest=ARENA/'weights'/(args.name+'_'+kind)
        dest.mkdir(exist_ok=False)
        model=Predict(kind=='m1').to(device)
        opt=torch.optim.AdamW(model.parameters(),lr=.009)
        best=float('inf');history=[]
        def loss(batch):
            y=batch.y[batch.m];pred=model(batch.x)[batch.m]
            return F.binary_cross_entropy_with_logits(pred,y)
        for i in range(1,161):
            opt.zero_grad(set_to_none=True);err=loss(train);err.backward()
            nn.utils.clip_grad_norm_(model.parameters(),1,error_if_nonfinite=True)
            opt.step()
            if i%5==0:
                with torch.no_grad():vl=float(loss(dev))
                history.append((i,float(err.detach()),vl))
                if vl<best:
                    best=vl
                    snap=(copy.deepcopy(model.state_dict()),copy.deepcopy(opt.state_dict()),i)
        model.load_state_dict(snap[0])
        model.dump(dest/'risk.bin')
        torch.save(dict(model=snap[0],opt=snap[1],rng=torch.get_rng_state()),dest/'model.pt')
        res=audit(model,dev,rate)
        save(dest/'metrics.json',dict(train=train.stats,dev=dev.stats,loss=history,eval=res,step=snap[2],
              sha=sha(dest/'risk.bin'),kind=kind,seed=51011,elapsed=time.perf_counter()-t))
        print(kind,snap[2],res,flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('--train',default='long_train')
    p.add_argument('--dev',default='long_base')
    main(p.parse_args())
