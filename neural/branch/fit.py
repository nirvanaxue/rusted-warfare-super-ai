"""Masked advantage regression and ranking on paired interventions; no online gradient updates."""
from __future__ import annotations
import argparse,json,math,random,struct
from pathlib import Path
from collections import Counter,defaultdict
import torch
from torch import nn
from .table import ROOT,arena,sha,NAMES,make
from .series import A
D,H,K=68,32,6
def configure(actions):
    global K,NAMES
    if actions not in (6,11):raise ValueError('action space')
    K=actions
    NAMES=NAMES[:7]+(('relief','shortRange','bait','pick','singleDive')if K==11 else ())
SEEDS=(231073,454817,902413)
def read(label):
    path=ROOT/label
    if not (path/'table.json').exists():make(label)
    item=arena.read(path/'table.json')
    if item['source']!=sha(path/'done.json'):raise ValueError('changed data')
    return item['rows']

def tensors(rows):
    x=torch.tensor([r['x']for r in rows],dtype=torch.float32)
    y=torch.tensor([[0. if j==None else j[0] for j in r['targets'][1:]] for r in rows])
    mask=torch.tensor([[j!=None for j in r['targets'][1:]] for r in rows],dtype=torch.bool)
    counts=Counter((r['source'],r['room'])for r in rows)
    w=torch.tensor([(.6 if K==11 and r['source']=='rangeA' else 1.)/math.sqrt(counts[(r['source'],r['room'])])for r in rows]).float()
    if not torch.isfinite(x).all() or x.shape[1]!=D:raise ValueError('observations')
    return x,y,mask,w/w.mean()

def model(h=H):
    return nn.Sequential(nn.Linear(D,h),nn.Tanh(),nn.Linear(h,K)) if h else nn.Linear(D,K)
def fit_one(train,valid,h,seed):
    torch.manual_seed(seed)
    m=model(h)
    x,y,mask,w=train
    val,vy,vm,vw=valid
    opt=torch.optim.AdamW(m.parameters(),lr=.0028 if h else .004,weight_decay=.05)
    best=float('inf');step=0;chosen=None
    for epoch in range(55):
        m.train()
        for ids in torch.randperm(len(x)).split(80):
            actual=y[ids];active=mask[ids]
            z=m(x[ids])
            error=nn.functional.smooth_l1_loss(z,actual,beta=.38,reduction='none')
            weight=active.float()*(1+.65*actual.abs())
            loss=(weight*error).sum(1)/weight.sum(1).clamp(min=1)
            # Teach the network which move to prefer where two legal moves disagree.
            dz=z[:,:,None]-z[:,None,:]
            dy=actual[:,:,None]-actual[:,None,:]
            pairs=active[:,:,None]&active[:,None,:]&(dy>.09)
            rank=(nn.functional.softplus(-dz*4)*pairs*dy.abs()).sum((1,2))/pairs.sum((1,2)).clamp(min=1)
            cost=((loss+.085*rank)*w[ids]).mean()
            opt.zero_grad();cost.backward();nn.utils.clip_grad_norm_(m.parameters(),.85);opt.step()
        m.eval()
        with torch.no_grad():
            pred=m(val)
            loss=float(((pred-vy).square()*vm.float()*vw[:,None]).sum()/vm.sum())
        if loss+1e-6<best:
            best=loss;step=epoch+1;chosen={k:v.detach().clone()for k,v in m.state_dict().items()}
        if epoch+1-step>=13:break
    m.load_state_dict(chosen);m.eval()
    return m,dict(epoch=step,mse=best)
def unpack(rows):
    pairs=[r['targets'][1:]for r in rows]
    return torch.tensor([[[0.,0.,0.,0.,0.,0.]if v is None else v for v in line]for line in pairs],dtype=torch.float32)
def summarize(rows,selected,bootstrap=False):
    pieces=unpack(rows)
    gathered=torch.cat((torch.zeros(len(rows),1,6),pieces),1)[torch.arange(len(rows)),selected]
    n=(selected>0).sum().item()
    if not len(rows):raise ValueError('empty subset')
    avg=gathered.mean(0).tolist()
    choice=Counter(NAMES[int(i)]for i in selected)
    out=dict(n=len(rows),acted=n,choices=dict(choice),mean=avg[0],short=avg[1],late=avg[2],world=avg[3],
             firing=avg[4],better=int((gathered[:,0]>.05).sum()),worse=int((gathered[:,0]<-.05).sum()))
    if bootstrap:
        blocks=defaultdict(list)
        for row,y in zip(rows,gathered.tolist()):blocks[row['family']].append(y[0])
        values=[sum(q)/len(q)for q in blocks.values()]
        rng=random.Random(174701);z=sorted(sum(rng.choices(values,k=len(values)))/len(values) for _ in range(10000))
        out['family_mean']=sum(values)/len(values)
        out['family_ci']=[z[250],z[9749]]
        out['block_count']=len(blocks)
    return out
def predict(models,stats,rows,allowed):
    mu,scale=stats
    x,y,mask,_=tensors(rows)
    with torch.no_grad():
        z=torch.stack([m(((x-mu)*scale).clamp(-4,4))for m in models],0)
    score=z.mean(0)-.5*z.std(0,unbiased=False)
    return score.masked_fill(~(mask&allowed[None,:]),-100),y,mask
def choose(score,thr):
    best,actions=score.max(1)
    return torch.where(best>thr,1+actions,0)
def conventional(rows):
    take=[]
    for r in rows:
        x=r['x']
        a=2 if x[37]<.55 and x[41]>0 else 4 if x[47] and x[58] else 3 if x[53]>.18 else 1
        take.append(a if r['targets'][a]!=None else 0)
    return torch.tensor(take)
def assess(rows,models,stats,allowed,threshold):
    score,y,mask=predict(models,stats,rows,allowed)
    acts=choose(score,threshold)
    best=y.masked_fill(~mask,-10)
    always={NAMES[i]:summarize(rows,mask[:,i-1].long()*i)for i in range(1,K+1)}
    return dict(policy=summarize(rows,acts,True),oracle=summarize(rows,choose(best,0)),
                fixed=summarize(rows,conventional(rows)),single=always)
def dump(models,stats,allowed,threshold,path):
    with path.open('wb')as file:
        file.write(struct.pack('>iiiiiif',0x42524331,D,H,K,len(models),
                               sum(1<<(i+1) for i,v in enumerate(allowed)if v),float(threshold)))
        for v in list(stats)+[a for m in models for a in m.parameters()]:
            file.write(v.detach().numpy().astype('>f4').tobytes())
def fit(name,sources):
    torch.set_num_threads(1)
    out=A/'weights'/name
    sets={'train':[],'valid':[]}
    source={}
    check=set()
    for n in sources:
        rows=read(n)
        source[n]=sha(ROOT/n/'table.json')
        for r in rows:
            if r['split']=='test':raise ValueError('reserved set in fit')
            if r['key'] in check:continue
            check.add(r['key']);sets[r['split']].append(r)
    fam={k:sorted(set(r['family']for r in rows))for k,rows in sets.items()}
    configure(len(sets['train'][0]['targets'])-1)
    if set(fam['train'])&set(fam['valid']):raise ValueError('family drift')
    train=tensors(sets['train']);dev=tensors(sets['valid'])
    x=train[0];stats=(x.mean(0),x.std(0).clamp(min=.075).reciprocal())
    norm=lambda data:(((data[0]-stats[0])*stats[1]).clamp(-4,4),*data[1:])
    # Very rare opportunities remain under the existing controller.
    supported=train[2].sum(0)>=65
    runs=[fit_one(norm(train),norm(dev),H,i) for i in SEEDS]
    models=[m for m,_ in runs]
    linear,lin_report=fit_one(norm(train),norm(dev),0,SEEDS[0])
    scores,_,_=predict(models,stats,sets['valid'],supported)
    options=[]
    for margin in (.035,.06,.09,.12,.16,.20,.26):
        result=summarize(sets['valid'],choose(scores,margin))
        options.append(dict(threshold=margin,**result))
    candidates=[v for v in options if v['acted']>=max(10,len(sets['valid'])*.045)]
    pick=max(candidates or options,key=lambda q:q['mean']-.005*(q['worse']>q['better']))
    threshold=pick['threshold']
    out.mkdir(exist_ok=False)
    dump(models,stats,supported,threshold,out/'moves.bin')
    torch.save(dict(stats=stats,models=[m.state_dict()for m in models],allowed=supported,threshold=threshold),out/'moves.pt')
    doc=dict(inputs=source,seed=SEEDS,fit=[a for _,a in runs],threshold=threshold,families=fam,
             mask=supported.tolist(),moves=NAMES,thresholds=options,linear=lin_report,training=sha(Path(__file__)),
             rows={k:len(v)for k,v in sets.items()},support=train[2].sum(0).tolist(),sha=sha(out/'moves.bin'))
    for k,rows in sets.items():
        doc[k]=assess(rows,models,stats,supported,threshold)
        doc[k]['linear']=assess(rows,[linear],stats,supported,threshold)['policy']
        print(k,doc[k]['policy'])
    arena.write(out/'fit.json',doc)
    print(doc['sha'],threshold,doc['support'])
def test(name,dataset):
    torch.set_num_threads(1)
    out=A/'weights'/name
    spec=arena.read(out/'fit.json')
    configure(len(spec['moves'])-1)
    if sha(out/'moves.bin')!=spec['sha']:raise ValueError('policy changed')
    pack=torch.load(out/'moves.pt',weights_only=True,map_location='cpu')
    models=[]
    for v in pack['models']:
        m=model();m.load_state_dict(v);m.eval();models.append(m)
    rows=read(dataset)
    families=sorted(set(r['family']for r in rows))
    if set(families)&set(sum(spec['families'].values(),[])) or any(r['split']!='test'for r in rows):
        raise ValueError('reserved set is not independent')
    result=assess(rows,models,pack['stats'],pack['allowed'],pack['threshold'])
    arena.write(out/(dataset+'.json'),dict(report=result,families=families,
            weights=spec['sha'],table=sha(ROOT/dataset/'table.json')))
    print(result['policy'])
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('action',choices=['fit','test']);p.add_argument('label');p.add_argument('batches',nargs='+')
    args=p.parse_args()
    if args.action=='fit':fit(args.label,args.batches)
    else:test(args.label,*args.batches)
