"""Alignment and paired outcomes. No raw replay observations are passed to the model."""
from collections import defaultdict, Counter
import argparse
from functools import lru_cache
import math
import random
import statistics
from .field import ARENA,arena,sha,json,re

TYPES='other builder fighter light heavy jet t2 t3 airtech aa2 mine airfield tower aa battleship engineer assist'.split()
SCORE={'win':1.,'loss':0.,'timeout':.5,'draw':.5}


def load_batch(name,partial=False):
    path=ARENA/name
    p=arena.read(path/'plan.json')
    if partial and not (path/'report.json').exists():
        rows=[arena.read(f) for f in sorted(path.glob('match-*/audit.json'))]
    else:
        rs=arena.read(path/'report.json')
        if rs['plan']!=sha(path/'plan.json') or len(rs['rows'])!=len(p['jobs']):raise ValueError(name)
        rows=rs['rows']
    for row in rows:
        job=p['jobs'][row['index']]
        if any(row[k]!=job[k] for k in ('side','opp','map','seat','arm','family','split')):
            raise ValueError('mismatched jobs')
        if row['ticks']>job['match']['seconds']*60:raise ValueError('duration')
    return p,rows


def log(name,row):
    file=arena.job(ARENA/name,row['index'])/'engine.log'
    if sha(file)!=row['log']:raise ValueError('trace mismatch')
    return file.read_text('utf-8',errors='replace')


def frames(text):
    return [json.loads(line[6:]) for line in text.splitlines() if line.startswith('F_OBS ')]


def orders(text):
    for t,k,actor,what,unit,x,y in re.findall(
            r'^F_ORDER (\d+) (\d+) (-?\d+) (\w+) (\S+) (-?\d+) (-?\d+)',text,re.M):
        yield int(t),int(k),int(actor),what,unit,int(x),int(y)


def events(text):
    for result,t,k,actor in re.findall(r'^F_(APPLY|REJECT) (\d+) (\d+) (-?\d+)',text,re.M):
        yield int(t),int(k),int(actor),result=='APPLY'


def alignment(name):
    p,rows=load_batch(name)
    c=Counter()
    eligible=Counter()
    boundary=Counter()
    bytime=Counter()
    overlaps=Counter()
    included=0
    ignored=0
    for r in rows:
        if not r['verified']:continue
        txt=log(name,r)
        obs=frames(txt)
        groups=defaultdict(list)
        for t,k,*other in orders(txt):
            c[k]+=1
            if t<=25:
                ignored+=1
                continue
            j=(t-50)//150
            if j>=len(obs) or not obs[j][0]<t<=obs[j][0]+150:raise ValueError((name,r['index'],t))
            if (t-25)%25:raise ValueError('unexpected order cadence')
            eligible[k]+=1
            if (t-25)%150==0:boundary[k]+=1
            bytime[(t-25)%150]+=1
            groups[j].append(k)
            included+=1
        for k in range(len(obs)):
            overlaps[len(groups[k])]+=1
    out=dict(verified=sum(r['verified'] for r in rows),raw=sum(c.values()),opening=ignored,post_open=included,
             same_tick=sum(boundary.values()),by_time=bytime,orders_per_window=overlaps,
             by_type={n:[boundary[i],eligible[i]] for i,n in enumerate(TYPES)})
    print(name,out)
    arena.write(ARENA/name/'alignment.json',out)


def tag(r):return r['map'],r['seat'],r['opp'],r['seed'],r['side']


def bound(vals):
    if not vals:return None
    rng=random.Random(20261216)
    boots=sorted(sum(rng.choices(vals,k=len(vals)))/len(vals) for _ in range(5000))
    return [round(q,5) for q in (sum(vals)/len(vals),boots[124],boots[4874])]


def summary(names,ref,partial=False):
    a={}
    variants={}
    base=None
    paired={}
    case_order=[]
    for n in names:
        p,rows=load_batch(n,partial)
        for r in rows:
            key=tag(r)
            group=r['arm']
            if (key,group) in a:raise ValueError(f'repeated fixture {key} {group}')
            a[key,group]=r
            variants.setdefault(group,{})[key]=(n,r)
    for group,records in variants.items():
        pairs=[]
        for k,(n,r) in records.items():
            if k[-1]!=0:continue
            twin=(*k[:-1],1)
            if all((kk,x) in a and a[kk,x]['verified'] for kk in (k,twin) for x in (group,ref)):
                pairs.extend([k,twin])
        w=Counter()
        families=defaultdict(list)
        gaps=defaultdict(list)
        orderdiff=0
        issued=0
        rejections=0
        no_change=[]
        effect=[]
        for k in pairs:
            z,r=a[k,ref],a[k,group]
            n=records[k][0]
            q=variants[ref][k][0]
            branch=arena.read(arena.job(ARENA/n,r['index'])/'match.json')
            orig=arena.read(arena.job(ARENA/q,z['index'])/'match.json')
            if orig!=branch:raise ValueError('unmatched settings')
            w[r['outcome']]+=1
            families[r['family']].append(SCORE[r['outcome']])
            gap=SCORE[r['outcome']]-SCORE[z['outcome']]
            gaps[r['family']].append(gap)
            orderdiff+=z['command_sha']!=r['command_sha']
            issued+=r['issued']
            rejections+=r['rejections']
            if z['command_sha']==r['command_sha']:no_change.append(list(k))
            if gap:effect.append([*k,z['outcome'],r['outcome']])
        totals=[statistics.mean(q) for q in families.values()]
        diff=[statistics.mean(q) for q in gaps.values()]
        paired[group]=dict(games=len(pairs),families=len(totals),results=w,scores=bound(totals),delta=bound(diff),
                           changed=orderdiff,applied=issued,rejected=rejections,same=no_change,outcome_changes=effect)
        print(group,len(pairs),dict(w),'delta',paired[group]['delta'],'changed',orderdiff,'issued',issued,'failed',rejections)
    return paired


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('names',nargs='+')
    p.add_argument('--reference',default='observe')
    p.add_argument('--partial',action='store_true')
    p.add_argument('--align',action='store_true')
    p.add_argument('--out')
    a=p.parse_args()
    if a.align:
        for n in a.names:alignment(n)
    else:
        stats=summary(a.names,a.reference,a.partial)
        if a.out:arena.write(ARENA/(a.out+'.json'),stats)
