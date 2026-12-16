"""Check Java, PyTorch and portable single-step crossing policies on fresh rollouts."""
import argparse
import json
import numpy as np
import onnx
import onnxruntime as ort
import torch
from .harbor import MODELS,Crossing,corpus,Batch,H,D,Q,SCALE,save
from .fieldstats import ARENA,load_batch,log,frames,sha
from .navigator import public,nn


class Inference(torch.nn.Module):
    def __init__(self,net):
        super().__init__();self.encoder=net.encoder;self.head=net.score;self.gru=net.gru

    def forward(self,obs,prior,proposals):
        if self.gru:
            _,h=self.encoder(obs[:,None],prior[None]);h=h[0]
        else:h=self.encoder(obs).tanh()+prior*0
        logits=self.head(torch.cat([h[:,None,:].expand(-1,48,-1),proposals],2))
        return logits.sigmoid(),h


def check(kind,games):
    key='seaM'+kind[-1];root=MODELS/('sea_cross_'+kind)
    model=Crossing(kind=='m1').eval()
    model.load_state_dict(torch.load(root/'state.pt',weights_only=True,map_location='cpu')['model'])
    model.export(root/'readback.bin')
    if sha(root/'readback.bin')!=sha(root/'cross.bin'):raise ValueError('checkpoint changed')
    export=root/'cross.onnx'
    io=Inference(model).eval()
    torch.onnx.export(io,(torch.zeros(1,D),torch.zeros(1,H),torch.zeros(1,48,Q)),export,
             input_names=['observation','hidden','candidates'],output_names=['prediction','next_state'],
             opset_version=17,dynamo=False)
    onnx.checker.check_model(str(export))
    cfg=ort.SessionOptions();cfg.intra_op_num_threads=1
    session=ort.InferenceSession(str(export),cfg,providers=['CPUExecutionProvider'])
    mx=error=steps=records=count=0
    for name in games:
        p,rows=load_batch(name)
        if p['models'][key]!=sha(root/'cross.bin'):raise ValueError('wrong model')
        for r in rows:
            if key not in r['arm'] or not r['verified']:continue
            s=log(name,r)
            o=frames(s)
            eco=[list(map(int,line.split()[1:]))for line in s.splitlines() if line.startswith('SEA_E ')]
            x=np.array([t[1]+[min(4,v/d)for v,d in zip(z[1:],SCALE)]for t,z in zip(o,eco,strict=True)],'f')
            with torch.no_grad():
                a=torch.from_numpy(x)
                states=model.encoder(a[None])[0][0]if model.gru else model.encoder(a).tanh()
            last=np.zeros((1,H),'f')
            proposals={}
            for line in s.splitlines():
                if not line.startswith('SEA_PRED '):continue
                tick,site,q,y=json.loads(line[9:]);j=(tick-25)//150
                proposals.setdefault(j,[]).append((q,y))
            for j in range(len(x)):
                candidates=proposals.get(j,[])
                feature=np.zeros((1,48,Q),'f')
                for l,(q,_) in enumerate(candidates):feature[0,l]=q
                z,last=session.run(None,dict(observation=x[j:j+1],hidden=last,candidates=feature))
                mx=max(mx,float(np.abs(last-states[j].numpy()).max()))
                steps+=1
                for l,(q,y) in enumerate(candidates):
                    with torch.no_grad():
                        value=model.score(torch.cat([states[j],torch.tensor(q,dtype=torch.float32)])).sigmoid().numpy()
                    error=max(error,float(np.abs(value-y).max()))
                    mx=max(mx,float(np.abs(value-z[0,l]).max()))
                    records+=1
            count+=1
    if not records or max(mx,error)>.0003:raise ValueError(('parity',kind,records,mx,error))
    result=dict(sha=sha(export),size=export.stat().st_size,games=count,observations=steps,
                predictions=records,java_max=error,onnx_max=mx)
    print(kind,result,flush=True)
    save(root/'parity.json',result)


def distance_control():
    runs=['sea_home','sea_homevariants','sea_basins','sea_experts']
    used=set()
    train=Batch(corpus(runs,'train',used),'cpu')
    dev=Batch(corpus(runs,'dev',used),'cpu')
    # Fit a distance-only frequency table on training data. Report the hard subset separately.
    report={}
    for name in ['m0','m1']:
        root=MODELS/('sea_cross_'+name)
        model=Crossing(name=='m1').eval()
        model.load_state_dict(torch.load(root/'state.pt',weights_only=True,map_location='cpu')['model'])
        with torch.no_grad():pred=model(dev).sigmoid()
        report[name]={}
        for col in (0,1,2):
            x=(train.q[:,0]*5).int().clamp(max=14)
            t=(dev.q[:,0]*5).int().clamp(max=14)
            means=torch.stack([(train.y[(x==j)&train.valid[:,col],col].sum()+1)/(((x==j)&train.valid[:,col]).sum()+2)
                               for j in range(15)])
            mask=dev.valid[:,col] & (dev.q[:,0]>=.6)
            y=dev.y[mask,col];a=pred[mask,col]
            ids=a.argsort();l=max(1,len(y)//4)
            report[name][col]=dict(n=len(y),mean=y.mean().item(),baseline=(means[t[mask]]-y).square().mean().item(),
                  brier=(y-a).square().mean().item(),low=y[ids[:l]].mean().item(),high=y[ids[-l:]].mean().item())
    save(ARENA/'sea_distance.json',report)
    print(report,flush=True)


def nav(games):
    root=MODELS/'sea_opening'
    net=nn.Sequential(nn.Linear(24,16),nn.Tanh(),nn.Linear(16,4))
    net.load_state_dict(torch.load(root/'state.pt',weights_only=True,map_location='cpu'))
    errs=[];feature=[]
    for name in games:
        p,rows=load_batch(name)
        if p['models']['seaNav']!=sha(root/'nav.bin'):raise ValueError('stale')
        for r in rows:
            if 'seaNav' not in r['arm'] or not r['verified']:continue
            s=log(name,r)
            t,k,x,y=next(json.loads(line[8:])for line in s.splitlines()if line.startswith('SEA_NAV '))
            xp=public(s,r['team'])
            feature.append(float(np.max(np.abs(xp-x))))
            errs.append(float(np.max(np.abs(net(torch.tensor(x,dtype=torch.float32)).detach().numpy()-y))))
    result=dict(records=len(errs),feature_max=max(feature),network_max=max(errs))
    print(result)
    save(root/'parity.json',result)
    if max(feature+errs)>.0002:raise ValueError('bad opening')


if __name__=='__main__':
    a=argparse.ArgumentParser();a.add_argument('games',nargs='*');a.add_argument('--distance',action='store_true')
    opt=a.parse_args()
    if opt.distance:distance_control()
    if opt.games:
        for k in ('m0','m1'):check(k,opt.games)
        nav(opt.games)
