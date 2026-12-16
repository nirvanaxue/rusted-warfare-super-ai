"""Supervised reach / construction / retention model. The examples are real dispatched engineers."""
import argparse
from collections import Counter
import base64
import copy
import gzip
import hashlib
import math
from pathlib import Path
import re
import struct
import time
import xml.etree.ElementTree as ET
import zlib
import numpy as np
import torch
from torch import nn
from torch.nn import functional as F
from .maritime import trips
from .fieldstats import ARENA,load_batch,log,frames,arena,sha
from .layouts import FOLDER
from .field import b
from .train import save
import map_preview_audit as parser

D=55
Q=9
H=32
T=32
MODELS=ARENA/'weights'
SCALE=[6,6,6,3,3,4,4]


def static_spawns(file):
    """Only public numbered TMX markers. No actor positions or hidden state."""
    xml=ET.parse(file).getroot()
    labels={}
    for ref in xml.findall('tileset'):
        sheet=parser.tileset(ref.get('source')) if ref.get('source') else ref
        for tile in sheet.findall('tile'):
            if parser.marker(tile)!='starts':continue
            side=int(tile.find('properties/property[@name="team"]').get('value'))
            labels[int(ref.get('firstgid'))+int(tile.get('id'))]=side
    seats={}
    for layer in xml.findall('layer'):
        data=layer.find('data')
        payload=base64.b64decode(data.text)
        raw={'gzip':gzip.decompress,'zlib':zlib.decompress,None:bytes}[data.get('compression')](payload)
        w=int(layer.get('width'))
        for i,(gid,) in enumerate(struct.iter_unpack('<I',raw)):
            slot=labels.get(gid&0x1fffffff)
            if slot is None:continue
            seats[slot]=(20*(i%w)+10,20*(i//w)+10)
    return seats


def where(r):
    if r['split']=='reused':
        return 'dev' if (r['family']-1000)%4==3 else 'train'
    return r['split']


def example(name,r,job,seats):
    txt=log(name,r)
    t=frames(txt)
    h=seats[r['team']];enemy=seats[0 if r['team'] else r['seat']]
    meta=re.search(r'^SEA_MAP (\d+) (\d+) (\d+) (\d+) ([\d.E\-]+) (\d+) ([-\d.E]+)',txt,re.M)
    span=math.dist(h,enemy)
    if abs(float(meta[7])-span)>1:raise ValueError((r['map'],'public start mismatch'))
    pools,remote,coast,water=map(float,meta.groups()[1:5])
    eco=[list(map(int,line.split()[1:])) for line in txt.splitlines() if line.startswith('SEA_E ')]
    if len(eco)!=len(t) or any(a[0]!=b[0] for a,b in zip(t,eco)):raise ValueError('state misaligned')
    state=np.array([a[1]+[min(4,v/d) for v,d in zip(z[1:],SCALE)] for a,z in zip(t,eco)],dtype=np.float32)
    dispatched={(int(tick),int(w)):(int(x),int(y)) for tick,w,x,y in re.findall(
        rf'^CRIMSON_DISPATCH team={r["team"]} tick=(\d+) id=(\d+) x=(\d+) y=(\d+)',txt,re.M)}
    rows=[]
    records,_=trips(txt,r['ticks'])
    for e in records:
        pos=dispatched[e['t'],e['u']]
        depth=math.dist(pos,h)
        gap=math.dist(pos,enemy)
        vector=[min(5,e['d']/1000),min(5,e['n']/4),min(5,depth/1200),min(5,gap/1200),
                min(3,depth/span),min(3,gap/span),remote/pools,coast/pools,water]
        # The clock index is the last snapshot at or before this decision.
        step=(e['t']-25)//150
        completed=e['complete'] is not None
        censored=e['reason']=='censored'
        yes=[e['near'] is not None,completed,e['kept'] is True]
        valid=[not censored or yes[0],
               completed or (not censored and (e['reason']!='started' or r['ticks']-e['stop']>=5400)),
               e['kept'] is not None or (not censored and e['reason']!='started')]
        rows.append((step,vector,yes,valid))
    return state,rows


def corpus(names,part,used):
    episodes=[]
    for name in names:
        p,rows=load_batch(name)
        maps={q['id']:q for q in p['maps']}
        starts={}
        for r in rows:
            if not r['verified'] or where(r)!=part:continue
            if r['map'] not in starts:
                folder=FOLDER if r['split']=='reused' else b.HOME/'assets/maps/skirmish'
                file=folder/maps[r['map']]['name']
                if sha(file)!=maps[r['map']]['sha']:raise ValueError('Map changed')
                starts[r['map']]=static_spawns(file)
            obs,samples=example(name,r,p['jobs'][r['index']],starts[r['map']])
            prefix=b'';keys=[]
            for x in obs:
                prefix=hashlib.sha256(prefix+x.tobytes()).digest()
                keys.append(prefix)
            distinct=[]
            for j,q,y,valid in samples:
                k=hashlib.sha256(keys[j]+np.asarray(q,'f').tobytes()).digest()
                if k not in used and any(valid):distinct.append((j,q,y,valid));used.add(k)
            if distinct:episodes.append((obs[:distinct[-1][0]+1],distinct,r['family']))
    return episodes


class Batch:
    def __init__(self,items,device):
        self.x=nn.utils.rnn.pad_sequence([torch.from_numpy(t[0]) for t in items],batch_first=True).to(device)
        pairs=[(i,j,q,y,valid) for i,(_,samples,_) in enumerate(items)for j,q,y,valid in samples]
        self.i,self.j,self.q,self.y,self.valid=[torch.tensor(v,device=device,dtype=k)
                  for v,k in zip(zip(*pairs),[torch.long,torch.long,torch.float32,torch.float32,torch.bool])]
        self.families=sorted(set(t[2] for t in items))
        self.stats=dict(families=self.families,games=len(items),distinct=len(pairs),observed=self.valid.sum(0).tolist(),
                        positive=(self.y*self.valid).sum(0).tolist())
        print(self.stats,flush=True)


class Crossing(nn.Module):
    def __init__(self,gru):
        super().__init__()
        self.gru=gru
        self.encoder=nn.GRU(D,H,batch_first=True) if gru else nn.Linear(D,H)
        self.score=nn.Sequential(nn.Linear(H+Q,T),nn.Tanh(),nn.Linear(T,3))

    def forward(self,b):
        if self.gru:h=self.encoder(b.x)[0][b.i,b.j]
        else:h=self.encoder(b.x[b.i,b.j]).tanh()
        return self.score(torch.cat([h,b.q],-1))

    def export(self,path):
        with path.open('wb')as f:
            f.write(struct.pack('>IIIIII',0x52574d32,D,Q,H,T,int(self.gru)))
            for t in self.parameters():f.write(t.detach().cpu().numpy().astype('>f4').tobytes())


def train(args):
    torch.manual_seed(23964);np.random.seed(23964)
    torch.backends.cudnn.deterministic=True
    torch.backends.cuda.matmul.allow_tf32=False
    torch.backends.cudnn.allow_tf32=False
    device='cuda' if torch.cuda.is_available()else 'cpu'
    used=set()
    train=Batch(corpus(args.runs,'train',used),device)
    valid=Batch(corpus(args.runs,'dev',used),device)
    if set(train.families)&set(valid.families):raise ValueError('Map leak')
    if args.audit:return
    rate=(train.valid*train.y).sum(0)/train.valid.sum(0)
    for kind in ('m0','m1'):
        model=Crossing(kind=='m1').to(device)
        opt=torch.optim.AdamW(model.parameters(),lr=.005)
        best=float('inf');history=[]
        start=time.monotonic()
        for epoch in range(1,141):
            opt.zero_grad(set_to_none=True)
            loss=F.binary_cross_entropy_with_logits(model(train)[train.valid],train.y[train.valid])
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(),1.,error_if_nonfinite=True)
            opt.step()
            if epoch%4==0:
                with torch.no_grad():
                    dev=float(F.binary_cross_entropy_with_logits(model(valid)[valid.valid],valid.y[valid.valid]))
                history.append([epoch,float(loss.detach()),dev])
                if dev<best:
                    best=dev
                    snap=copy.deepcopy(model.state_dict()),copy.deepcopy(opt.state_dict()),epoch
            if epoch>=4 and epoch>=snap[2]+40:break
        model.load_state_dict(snap[0])
        with torch.no_grad():output=model(valid).sigmoid()
        cal={}
        for k,label in enumerate(['arrive','build','hold90']):
            use=valid.valid[:,k]
            pred=output[use,k]
            truth=valid.y[use,k]
            ids=pred.argsort(descending=True)
            mid=max(1,len(ids)//4)
            cal[label]=dict(brier=float(((pred-truth)**2).mean()),constant=float(((truth-rate[k])**2).mean()),
                  high=float(truth[ids[:mid]].mean()),low=float(truth[ids[-mid:]].mean()),n=len(ids),qsize=mid)
        path=MODELS/(args.prefix+'_'+kind)
        path.mkdir(exist_ok=False)
        model.export(path/'cross.bin')
        torch.save(dict(model=snap[0],optimizer=snap[1],rng=torch.get_rng_state()),path/'state.pt')
        summary=dict(seed=23964,kind=kind,epoch=snap[2],train=train.stats,dev=valid.stats,results=cal,
               hash=sha(path/'cross.bin'),inputs={k:sha(ARENA/k/'report.json') for k in args.runs},
               time=time.monotonic()-start,history=history,device=device,code=sha(Path(__file__)))
        save(path/'metrics.json',summary)
        print(kind,summary['epoch'],cal,flush=True)


if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('prefix')
    a.add_argument('runs',nargs='+')
    a.add_argument('--audit',action='store_true')
    train(a.parse_args())
