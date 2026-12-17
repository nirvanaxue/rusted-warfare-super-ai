"""Extract 15-second exchanges only after the complete native replay has been verified.
No hidden state is used by the Java feature extractor. The second team's records supply future labels.
"""
from __future__ import annotations
from collections import Counter,defaultdict
from ..fieldstats import ARENA,arena,load_batch,log,sha
from ..field import RELEASE21
from pathlib import Path
import argparse,math,json
from statistics import mean
FIELDS='income cash mines fabs plants hq posts aa army value health_value hp strength strike ground anti cover air heavy mobile engaging armed_missiles'.split()

def both(s):
    return [int(z)for z in s.rstrip(',').split(',')if z]

def parse(txt,team,labels=False):
    scenes=defaultdict(dict)
    groups=[]
    roster={}
    stats={}
    for row in txt.splitlines():
        if not row.startswith('X_'):continue
        a=row.split()
        k=a[0]
        if k not in ['X_LIFE','X_DUEL','X_ECO','X_MIX']:continue
        side,t=int(a[1]),int(a[2])
        if labels and k=='X_LIFE':
            units=scenes[t][side]={}
            for e in a[3:]:
                i,v,f=map(int,e.split(':'))
                units[i]=(v,f)
        if labels and k=='X_DUEL' and len(a)==41:
            x=list(map(int,a[3:39]))
            groups.append((t,side,x,both(a[-2]),both(a[-1])))
        if side!=team:continue
        if k=='X_ECO':
            stats[t]=dict(zip(FIELDS,map(int,a[3:]),strict=True))
        elif k=='X_MIX':
            roster[t]={v.split(':')[0]:int(v.split(':')[1]) for v in a[3:]}
    examples=[]
    if labels:
        for t,side,x,ours,theirs in groups:
            if t+900 not in scenes or len(scenes[t])!=2 or len(scenes[t+900])!=2:continue
            def attrition(ids,j):
                prev=scenes[t][j];following=scenes[t+900][j]
                if not ids or any(k not in prev for k in ids):return None
                return round(sum(prev[k][0]*max(0,prev[k][1]-following.get(k,(0,0))[1])*.01 for k in ids))
            a=attrition(ours,side)
            b=attrition(theirs,next(k for k in scenes[t] if k!=side))
            if a==None or b==None:continue
            # Only compare damage sustained by the original groups. New arrivals are not free healing.
            if a+b<160 or abs(b-a)<max(70,.08*(a+b)):continue
            examples.append([side,t,a,b]+x)
    return stats,roster,examples

def collect(name,label):
    n='town_x_'+name
    p,rs=load_batch(n)
    kept=set();count=Counter();examples=[]
    for r in rs:
        if not r['verified']:raise ValueError('unverified')
        k=(r['map'],r['command_sha'])
        if k in kept:continue
        kept.add(k)
        txt=log(n,r)
        _,_,z=parse(txt,r['team'],True)
        count[r['family']]+=len(z)
        examples.extend([[r['family'],r['index']]+e for e in z])
    path=ARENA/('x_'+label+'.json')
    if path.exists():raise FileExistsError(path)
    out=dict(source=sha(ARENA/n/'report.json'),loader=sha(Path(__file__)),name=n,unique_streams=len(kept),
             matches=len(rs),families=count,examples=examples)
    print(dict(count),len(kept),len(examples),flush=True)
    if not examples:raise ValueError('empty')
    arena.write(path,out)

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('batch');p.add_argument('label');q=p.parse_args()
    collect(q.batch,q.label)
