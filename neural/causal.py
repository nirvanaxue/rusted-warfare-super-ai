"""Proof of equal command and observation prefixes. Later outcomes are audit data only."""
import collections
import hashlib
import argparse
from pathlib import Path
from .league import ROOT, ro, arena, sha


def prefix(path,end):
    digest=hashlib.sha256()
    n=0
    with path.open('rb') as f:
        if ro.utf(f)!='rustedWarfareReplay' or ro.fields(f,'ii')[1]!=96:
            raise ValueError(path)
        ro.utf(f);ro.value(f,'?')
        while True:
            kind,block=ro.block(f)
            if kind=='end':break
            if kind=='rc' and ro.value(block,'i')<end:
                n+=1
                data=block.getvalue()
                digest.update(len(data).to_bytes(4,'big')+data)
    return n,digest.hexdigest()


def data(name):
    root=ROOT/name
    report=arena.read(root/'report.json')
    if report['plan']!=sha(root/'plan.json'): raise ValueError('bad plan')
    for r,j in zip(report['rows'],arena.read(root/'plan.json')['jobs'],strict=True):
        d=arena.job(root,r['index'])
        if sha(d/'budget.json')!=r['budget_sha']: raise ValueError('bad data')
        yield r,j,d,arena.read(d/'budget.json')


def coverage(name):
    captured=collections.Counter()
    outside=collections.Counter()
    missing=collections.Counter()
    events=0
    for r,j,d,g in data(name):
        if not r['replay_ok']:continue
        for e in g['steps']:
            events+=1
            if e[5]:captured[e[5]]+=1
        for team,t,k,u,eligible in g['misses']:
            e=g['steps'][(t-25)//150]
            if t==25 or e[2][23] or t+25>=j['match']['seconds']*60:
                outside[k]+=1
            else: missing[k]+=1
    hit=sum(captured.values())
    out=dict(captured=captured,emergency_opening_terminal=outside,missing=missing,
             fraction=hit/(hit+sum(missing.values())),events=events)
    print(out)
    arena.write(ROOT/name/'coverage.json',out)


def reference(name,old):
    rows=[]
    for r,j,d,g in data(name):
        ref=arena.job(old,2*r['map']+1-r['side'])
        match=arena.read(ref/'match.json')
        if any(match[k]!=j['match'][k] for k in ['policies','map','seed','income','peace_seconds']):
            raise ValueError('old room differs')
        a=prefix(d/'replays/match.replay',r['ticks'])
        z=prefix(ref/'replays/match.replay',r['ticks'])
        rows.append(dict(index=r['index'],equal=a==z and r['replay_ok'],commands=a[0],digest=a[1]))
    print('equal',sum(r['equal'] for r in rows),len(rows),'commands',sum(r['commands'] for r in rows))
    arena.write(ROOT/name/'prefix.json',rows)


def compare(base,alternative):
    def key(j):return j['map'],j['side'],j['opponent'],j['match']['seed']
    ref={key(j):(r,j,d,g) for r,j,d,g in data(base)}
    plan=arena.read(ROOT/alternative/'plan.json')
    if plan['engine']!=arena.read(ROOT/base/'plan.json')['engine']:raise ValueError('build mismatch')
    tick=plan['config']['tick']
    k=(tick-25)//150
    rows=[]
    for r,j,d,g in data(alternative):
        b,s,bd,bg=ref[key(j)]
        if s['match']!=j['match']:raise ValueError('different fixtures')
        cmd=prefix(d/'replays/match.replay',tick)
        before=cmd==prefix(bd/'replays/match.replay',tick)
        obs=g['steps'][:k]==bg['steps'][:k] and g['steps'][k][:6]==bg['steps'][k][:6]
        commit=g['commits']
        ok=(before and obs and r['replay_ok'] and b['replay_ok'] and len(commit)==1
            and commit[0][2]==tick+25 and commit[0][4]>=0 and g['steps'][k][6]!=bg['steps'][k][6])
        row=dict(map=j['map'],side=j['side'],commands=cmd[0],prefix=before,state=obs,eligible=ok,
                 commit=commit,baseline=b['outcome'],intervention=r['outcome'])
        row['changes']={}
        for seconds in (10,30,90):
            n=k+seconds*60//150
            if min(len(g['steps']),len(bg['steps']))<=n:continue
            a,z=g['steps'][n][2],bg['steps'][n][2]
            row['changes'][seconds]={label:round((a[i]-z[i])*div,2) for i,label,div in [
                (2,'cash',4000),(3,'asset_proxy',40000),(4,'workers',5),(6,'mines',6),
                (10,'airfields',4),(12,'jets',5),(13,'interceptors',5),(26,'visible_pools',12)]}
        rows.append(row)
    arena.write(ROOT/alternative/'causal.json',rows)
    print('observations and commands',sum(r['prefix'] and r['state'] for r in rows),'of',len(rows))
    print(collections.Counter((r['baseline'],r['intervention']) for r in rows if r['eligible']))


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('source')
    p.add_argument('--old',type=Path)
    p.add_argument('--branch')
    args=p.parse_args()
    coverage(args.source)
    if args.old:reference(args.source,args.old)
    if args.branch:compare(args.source,args.branch)
