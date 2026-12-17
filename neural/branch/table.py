"""Separate complete frozen decisions from all outcome-only postgame counters."""
from __future__ import annotations
import json,math,statistics as st
from collections import Counter,defaultdict
from .series import ROOT,arena,sha,put
import sys

NAMES=('pass','focus','rotate','range','escort','interdict','dive')
def material(raw):
    # The originals in both local groups retain their unit IDs. Keep surviving
    # structure/HP and removals in the same units (health adjusted cost).
    return raw[1]-raw[0]
def strategic(raw):
    return raw[5]-raw[6]+.35*(raw[7]-raw[8])
def gain(ref,r,scale):
    a,b=(json.loads(s) for s in ref[9:11])
    x,y=(json.loads(s) for s in r[9:11])
    if not x:x=y
    if not a:a=b
    fast=material(x)-material(a)
    late=material(y)-material(b)
    team=strategic(y)-strategic(b)
    presence=(y[4]-b[4])/30.
    # A tiny firing bonus, capped so that it cannot pay for throwing a unit away.
    loss=.40*fast+.45*late+.15*max(-2*scale,min(2*scale,team))+.035*max(-scale,min(scale,presence))
    return [round(math.tanh(loss/scale),6),fast,late,round(team),round(presence),int(r[6])]
def table(label,partial=False):
    root=ROOT/label
    p=arena.read(root/'plan.json')
    end=None if partial else arena.read(root/'done.json')
    if end is not None and end['total']!=len(end['results']):raise ValueError('incomplete')
    rows=[];reject=Counter();seen=set()
    for j in p['rooms']:
        if not j['scenarios']:continue
        path=root/j['id']/'fork.tsv'
        if partial and not (path.parent/'complete.json').exists():continue
        if end is not None and sha(path)!=end['results'][j['id']]:raise ValueError('changed ledger')
        if sha(ROOT/p['source']/j['id']/'done.json')!=j['hash']:raise ValueError('changed source')
        groups=defaultdict(list)
        for line in path.read_text().splitlines():
            r=line.split('\t');groups[int(r[0])].append(r)
        for tick,*asked in j['scenarios']:
            g=groups[tick]
            if not g:raise ValueError('empty branch')
            if any(r[1]=='SKIP'for r in g):reject['ineligible']+=1;continue
            s=g[0]
            if s!=g[-1]:
                reject['repeat']+=1;continue
            if any(r[2:6]+r[7:9]!=s[2:6]+s[7:9]for r in g):reject['prefix']+=1;continue
            if int(s[4])!=tick+25 or len(s)!=13:raise ValueError('clock')
            mask=int(s[5])
            if [int(r[1])for r in g]!=[i for i in asked if (1<<i)&mask]:raise ValueError('incomplete mask')
            if s[3]in seen:reject['duplicate']+=1;continue
            seen.add(s[3])
            x=json.loads(s[7])
            if len(x)!=68 or not all(math.isfinite(v)for v in x):raise ValueError('invalid observation')
            scale=850+min(4800,430*(x[1]+x[16]))
            targets=[None]*7
            for act in g[1:-1]:
                targets[int(act[1])]=gain(s,act,scale)
            rows.append(dict(source=p['source'],room=j['id'],age=tick,key=s[3],split=j['group'],family=j['family'],
                             x=x,targets=targets,mask=mask,scale=round(scale,1)))
    if end and end['good']!=len(rows)+reject['duplicate']:raise ValueError('population')
    return rows,reject
def profile(rows):
    values=defaultdict(list)
    for r in rows:
        for i,v in enumerate(r['targets']):
            if v is not None:values[NAMES[i]].append(v)
    def describe(x):
        return dict(legal=len(x),sent=sum(v[5]>0 for v in x),mean=round(st.mean(v[0]for v in x),5),
            up=sum(v[0]>.05 for v in x),down=sum(v[0]<-.05 for v in x),
            mean_15=round(st.mean(v[1]for v in x),1),mean_30=round(st.mean(v[2]for v in x),1))
    return {name:describe(v) for name,v in values.items()}
def make(label):
    rows,reject=table(label)
    root=ROOT/label
    obj=dict(source=sha(root/'done.json'),rows=rows,discarded=dict(reject),summary=profile(rows),split=dict(Counter(r['split']for r in rows)))
    arena.write(root/'table.json',obj)
    print(label,len(rows),reject,obj['split'])
    for k,v in obj['summary'].items():print(k,v)
if __name__=='__main__':
    for name in sys.argv[1:]:make(name)
