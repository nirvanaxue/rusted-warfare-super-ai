"""Family-weighted paired audit. Does not promote or publish a model."""
from argparse import ArgumentParser
from collections import Counter,defaultdict
import random
import statistics
from .causal import data
from .league import ROOT,arena,sha

POINTS=dict(win=1,loss=0,draw=.5,timeout=.5)


def family_scores(rows,maps):
    groups=defaultdict(list)
    for r in rows:
        groups[maps[r['map']]['family']].append(POINTS[r['outcome']])
    return {k:statistics.mean(v) for k,v in groups.items()}


def bounds(values):
    rng=random.Random(36191)
    boot=sorted(statistics.mean(rng.choices(values,k=len(values))) for _ in range(10000))
    return dict(mean=statistics.mean(values),low=boot[249],high=boot[9750])


def audit(name,keep):
    plan=arena.read(ROOT/name/'plan.json')
    slots=changes=holds=rejects=paid=deferred=completed=0
    choices=Counter()
    rows=[]
    for r,j,d,g in data(name):
        if r['index'] not in keep: continue
        rows.append(r)
        commits={entry[1]:entry[4] for entry in g['commits']}
        for e in g['steps']:
            if sum(e[3])<=1:continue
            slots+=1
            choices[e[6]]+=1
            changes+=int(e[6]!=e[5])
            if e[9]:
                deferred+=1
                status=commits.get(e[1],-1)
                if status==1: paid+=1
                elif status==0: holds+=1
                elif status<0: rejects+=1
        completed+=len(g['commits'])
    groups=family_scores(rows,plan['maps'])
    result=dict(games=len(rows),outcomes=Counter(r['outcome'] for r in rows),
                scored=bounds(list(groups.values())),families=len(groups),free=slots,
                changed=changes,commit_attempts=deferred,paid_orders=paid,holds=holds,
                failed_or_cut=rejects,commit_records=completed,action_counts=choices,
                timeout=sum(r['outcome']=='timeout' for r in rows)/len(rows))
    result['by_side']={s:Counter(r['outcome'] for r in rows if r['side']==s) for s in [0,1]}
    result['by_map']={m:Counter(r['outcome'] for r in rows if r['map']==m) for m in sorted(set(r['map'] for r in rows))}
    result['by_opponent']={m:Counter(r['outcome'] for r in rows if r['opponent']==m)
                           for m in sorted(set(r['opponent'] for r in rows))}
    return result,groups,rows


def review(names):
    plans=[arena.read(ROOT/name/'plan.json') for name in names]
    p=plans[0]
    if not all(plan['jobs']==p['jobs'] and plan['engine']==p['engine'] for plan in plans):
        raise ValueError('Mixed schedule or engine')
    jobs=p['jobs']
    for i,j in enumerate(jobs):
        z=jobs[i^1]
        if j['side']!=i%2 or z['map']!=j['map'] or z['opponent']!=j['opponent'] or z['match']['seed']!=j['match']['seed']:
            raise ValueError('Not side paired')
    bad={r['index']//2 for name in names for r in arena.read(ROOT/name/'report.json')['rows']
         if not r['replay_ok'] or not r['direct_factors']}
    keep=set(i for i in range(len(jobs)) if i//2 not in bad)
    output=dict(excluded=sorted(bad),scheduled=len(jobs),compared=len(keep),seconds=p['config']['seconds'],
                scope=p['config']['split'],models={})
    for i,name in enumerate(names):
        result,g,rows=audit(name,keep)
        if i==0:base,initial,prior=g,rows,result
        result['paired']=bounds([g[k]-base[k] for k in sorted(g)])
        result['command_changes']=sum(a['command_sha']!=z['command_sha'] for a,z in zip(initial,rows,strict=True))
        result['timeout_delta']=result['timeout']-prior['timeout']
        result['development_gain']=(result['paired']['low']>0 and result['timeout_delta']<=.03
                                   and result['changed']>0 and result['command_changes']>0)
        output['models'][name]=result
        print(name,result['outcomes'],result['paired'],result['changed'],result['paid_orders'],
              result['failed_or_cut'],result['development_gain'])
    arena.write(ROOT/('gate-'+'-'.join(names)+'.json'),output)
    return output


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('names',nargs='+')
    review(p.parse_args().names)
