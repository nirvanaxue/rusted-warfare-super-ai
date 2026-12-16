"""Freeze the candidate before external evaluation, score the 30-minute endpoint and late outcomes separately."""
import argparse
from collections import Counter,defaultdict
from pathlib import Path
import random
import statistics
from .fieldstats import ARENA,arena,load_batch,tag,SCORE,sha
from .layouts import MANIFEST

CONTROL='observe'
BUILD='release1'
CLOCK=900
SEED=93617
LOCK=ARENA/'external-plan.json'
OPTIONS=['net0','net0+release','net0+release+risk1']


def freeze():
    if LOCK.exists() or (ARENA/'external_eval').exists():raise ValueError('Evaluation already registered')
    plan,rs=load_batch('counter_test')
    if plan['engine']!=arena.read(ARENA/'build'/BUILD/'build.json')['engine']:raise ValueError('build')
    if any(not r['verified'] or r['split']!='dev' for r in rs):raise ValueError('Use clean development pairs')
    records={arm:{tag(r):r for r in rs if r['arm']==arm} for arm in OPTIONS}
    base=records['net0']
    if len(base)!=32 or not all(m.keys()==base.keys() for m in records.values()):raise ValueError('Missing pairs')
    def gain(arm,limit,rival):
        def score(r):
            return .5 if r['ticks']>limit*60 else SCORE[r['outcome']]
        by_group=defaultdict(list)
        for k,r in records[arm].items():
            if r['opp']==rival:by_group[r['family']].append(score(r)-score(base[k]))
        return statistics.mean(statistics.mean(v) for v in by_group.values())
    delta={arm:[gain(arm,t,o) for t in (1800,3600) for o in ('v110','v111')] for arm in OPTIONS}
    # A reaction extension must help on at least one matchup without trading away the other.
    # At the same score prefer the restrained recovery over an additional predictor.
    winner=max([arm for arm in OPTIONS if min(delta[arm])>=0],
               key=lambda arm:(sum(delta[arm]),-OPTIONS.index(arm)))
    actor=ARENA/'weights/projects0/actor.bin'
    forecast=ARENA/'weights/look0/forecast.bin'
    weights=dict(net0=sha(actor),look0=sha(forecast))
    if 'risk1' in winner:weights['risk1']=sha(ARENA/'weights/field_m1/risk.bin')
    if any(plan['models'][k]!=v for k,v in weights.items()):raise ValueError('Bad artifact')
    details=dict(chosen=winner,deltas=delta,build=BUILD,engine=plan['engine'],manifest=sha(MANIFEST),models=weights,
                 data=sha(ARENA/'counter_test/report.json'),seed=SEED,deadline=3600,normalization=CLOCK,
                 primary=1800,reference=CONTROL,rivals=['v111','v110'],selection='nonnegative within both references at both endpoints',
                 target=.55,one_sided_975=.5,minimum_relative=-.05,max_added_unresolved=.03,
                 resamples=10000,bootstrap_seed=36191,assignment='both sides for every layout variant and opponent')
    arena.write(LOCK,details)
    print(winner,delta,sha(LOCK))


def bounds(values):
    rng=random.Random(36191)
    draws=sorted(sum(rng.choices(values,k=len(values)))/len(values) for _ in range(10000))
    return [sum(values)/len(values),draws[249],draws[9750]]


def at(r,seconds):
    return 'open' if r['ticks']>seconds*60 or r['outcome']=='timeout' else r['outcome']


def summary(selected,groups,seconds):
    scores=dict(SCORE,open=.5)
    actual=Counter()
    reference=Counter()
    family=defaultdict(list)
    diff=defaultdict(list)
    by_style=defaultdict(list)
    by_side=defaultdict(Counter)
    changed=0
    for k in selected:
        a,b=groups[k]
        ka,kb=at(a,seconds),at(b,seconds)
        actual[ka]+=1;reference[kb]+=1
        by_side[a['side']][ka]+=1
        family[a['family']].append(scores[ka])
        diff[a['family']].append(scores[ka]-scores[kb])
        by_style[a['style']].append(scores[ka])
        changed+=a['command_sha']!=b['command_sha']
    f=[statistics.mean(v) for v in family.values()]
    d=[statistics.mean(v) for v in diff.values()]
    return dict(games=len(selected),families=len(f),candidate=actual,reference=reference,
                changed_full_games=changed,score=bounds(f),delta=bounds(d),
                unresolved_delta=(actual['open']-reference['open'])/len(selected),by_side=by_side,
                styles={k:statistics.mean(v) for k,v in by_style.items()},
                sensitivity_six_styles=bounds([statistics.mean(v) for v in by_style.values()]))


def evaluate(name):
    locked=arena.read(LOCK)
    p,rs=load_batch(name)
    maps=arena.read(MANIFEST)
    chosen=locked['chosen']
    if (locked['engine']!=p['engine'] or locked['models']!=p['models'] or p['clock']!=CLOCK or
        sha(MANIFEST)!=locked['manifest'] or maps!=p['maps'] or len(rs)!=384):raise ValueError('Lock mismatch')
    index={m['id']:m for m in maps if m['split']=='external'}
    groups={}
    bad=set()
    for r in rs:
        m=index[r['map']]
        j=p['jobs'][r['index']]
        if (r['seed']!=SEED+m['id'] or r['seat']!=m['seat'] or r['opp'] not in locked['rivals']
                or r['split']!='external' or j['match']['seconds']!=3600 or j['match']['income']!=2.5
                or m['family']!=r['family'] or r['arm'] not in (chosen,CONTROL)):
            raise ValueError('Bad fixture')
        if not r['verified']:bad.add(r['family'])
        pair=groups.setdefault(tag(r),[None,None])
        i=int(r['arm']==CONTROL)
        if pair[i] is not None:raise ValueError('duplicate')
        pair[i]=r
    if len(groups)!=192 or any(not all(v) for v in groups.values()):raise ValueError('missing comparisons')
    retained=[k for k,g in groups.items() if g[0]['family'] not in bad]
    out=dict(locked=sha(LOCK),report=sha(ARENA/name/'report.json'),candidate=chosen,
             excluded=sorted(bad),results={})
    for sec in (900,1800,3600):
        out['results'][sec]={}
        for opp in locked['rivals']:
            selected=[k for k in retained if k[2]==opp]
            r=summary(selected,groups,sec)
            out['results'][sec][opp]=r
            print(sec,opp,r['candidate'],r['reference'],[round(v,3) for v in r['score']],r['delta'],flush=True)
    out['meets_primary_screen']=all(r['families']>=20 and r['score'][0]>=.55 and r['score'][1]>.50
                and r['delta'][1]>=-.05 and r['unresolved_delta']<=.03 and r['changed_full_games']>0
                for r in out['results'][1800].values())
    print('primary screen',out['meets_primary_screen'])
    arena.write(ARENA/name/'decision.json',out)


if __name__=='__main__':
    arg=argparse.ArgumentParser()
    arg.add_argument('command',choices=['freeze','evaluate'])
    opts=arg.parse_args()
    if opts.command=='freeze': freeze()
    else:evaluate('external_eval')
