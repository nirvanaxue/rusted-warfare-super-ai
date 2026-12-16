"""Locked head-to-head test for the new strategy. Neither the map ID nor the seat goes into a policy."""
from __future__ import annotations
import argparse
from collections import Counter,defaultdict
from pathlib import Path
import random
import statistics
from .fieldstats import load_batch, tag,SCORE,ARENA,arena,sha
from .field_gate import at
from .tidework.worlds import MANIFEST, FOLDER
from .field import POLICIES

LOCK=ARENA/'sea_protocol.json'
TRIALS='sea_trials'
BASE='net0'
CHALLENGERS=['net0','netA','netB']
AGENTS=dict(net0='projects0',netA='sea_actor1',netB='sea_actor2')
PACKAGE='+seaPier+seaM0+seaScale+seaMass+watchdog'
OPP=('v110','v111')
SEED=612961
GROUPS={'all':None,'water':'blind_sea','land':'blind_land'}


def bounds(groups):
    if not groups:raise ValueError('Empty fixture set')
    sample=list(groups)
    rng=random.Random(41872)
    draws=sorted(sum(rng.choices(sample,k=len(sample)))/len(sample) for i in range(10000))
    return [statistics.mean(sample),draws[249],draws[9750]]


def points(r,t):
    return .5 if at(r,t)=='open' else SCORE[at(r,t)]


def select_policy():
    p,rs=load_batch(TRIALS)
    if any(r['split']!='dev' or not r['verified'] for r in rs):raise ValueError('Bad development fixtures')
    grouped={a:{tag(r):r for r in rs if r['arm']==a+PACKAGE}for a in CHALLENGERS}
    baseline=grouped[BASE]
    if len(baseline)!=32 or any(set(d)!=set(baseline) for d in grouped.values()):
        raise ValueError('Missing matched arm')
    records={}
    for a,trial in grouped.items():
        data={}
        for t in (1800,3600):
            for opponent in OPP:
                d=defaultdict(list)
                for k,r in trial.items():
                    if r['opp']==opponent:
                        d[r['family']].append(points(r,t)-points(baseline[k],t))
                data[f'{opponent}_{t}']=bounds([statistics.mean(v) for v in d.values()])
        records[a]=data
    # Two noisy reinforcement batches must not displace their parent just because one split looked good.
    valid=[a for a in CHALLENGERS if all(q[0]>=0 for q in records[a].values()) and
           (a==BASE or any(q[1]>0 for q in records[a].values()))]
    best=max(valid,key=lambda a:(sum(v[0] for v in records[a].values()),-CHALLENGERS.index(a)))
    return best,records


def freeze():
    if LOCK.exists() or (ARENA/'sea_confirm').exists():raise ValueError('Already frozen')
    chosen,comparison=select_policy()
    p=arena.read(ARENA/TRIALS/'plan.json')
    meta=arena.read(ARENA/'build/sea_flow/build.json')
    if p['engine']!=meta['engine']:raise ValueError('engine')
    maps=[m for m in arena.read(MANIFEST)if m['split'].startswith('blind_')]
    if (len(maps)!=80 or len({m['family']for m in maps})!=40 or len({m['sha']for m in maps})!=80
            or Counter(m['split'] for m in maps)!=dict(blind_sea=48,blind_land=32)
            or any(sha(FOLDER/m['name'])!=m['sha'] for m in maps)):raise ValueError('layouts')
    files={'look0':'look0/forecast.bin','net0':'projects0/actor.bin','seaM0':'sea_cross_m0/cross.bin'}
    files[chosen]=AGENTS[chosen]+'/actor.bin'
    models={k:sha(ARENA/'weights'/v)for k,v in files.items()}
    if any(p['models'][k]!=v for k,v in models.items()):raise ValueError('Artifact drift')
    evidence=dict(arm=chosen+PACKAGE,controller=chosen,files=files,models=models,engine=meta['engine'],
                  development=comparison,inputs=sha(ARENA/TRIALS/'report.json'),layouts=sha(MANIFEST),
                  build='sea_flow',maps=len(maps),families=40,opponents=OPP,base=BASE,base_seed=SEED,
                  games=640,limit=3600,clock=900,primary_seconds=1800,paired_bootstrap=10000,
                  gate=dict(mean=.55,lower=.5,relative_lower=-.05,unresolved_delta=.03),
                  interpretation='Separate paired family means and empirical intervals; report land and maritime setbacks.',
                  runner=sha(Path(__file__).with_name('field.py')),protocol=sha(Path(__file__)))
    arena.write(LOCK,evidence)
    print('Registered',evidence['arm'],sha(LOCK),flush=True)


def group(rows,clock):
    families,delta,styles=defaultdict(list),defaultdict(list),defaultdict(list)
    sides={0:Counter(),1:Counter()}
    pair=Counter();cand=Counter();ref=Counter()
    changed=0
    for a,z in rows:
        c=points(a,clock);b=points(z,clock)
        cr,br=at(a,clock),at(z,clock)
        cand[cr]+=1;ref[br]+=1
        sides[a['side']][cr]+=1
        styles[a['style']].append(c)
        families[a['family']].append(c)
        delta[a['family']].append(c-b)
        pair['better' if c>b else 'worse' if c<b else 'same']+=1
        changed+=a['command_sha']!=z['command_sha']
    s=[statistics.mean(v) for v in families.values()]
    d=[statistics.mean(v) for v in delta.values()]
    style={k:statistics.mean(v) for k,v in styles.items()}
    return dict(games=len(rows),families=len(families),candidate=cand,reference=ref,by_side=sides,
                direct=bounds(s),paired_delta=bounds(d),styles=style,by_generator=bounds(list(style.values())),
                matched=pair,changed=changed,open_delta=(cand['open']-ref['open'])/len(rows))


def evaluate():
    lock=arena.read(LOCK)
    root=ARENA/'sea_confirm'
    p,rs=load_batch(root.name)
    if (p['clock']!=lock['clock'] or p['engine']!=lock['engine'] or lock['layouts']!=sha(MANIFEST)
        or p['runner']!=lock['runner'] or lock['models']!=p['models'] or len(rs)!=640 or p['maps']!=arena.read(MANIFEST)
        or lock['inputs']!=sha(ARENA/TRIALS/'report.json') or lock['protocol']!=sha(Path(__file__))):
        raise ValueError('Lock mismatch')
    maps={m['id']:m for m in p['maps'] if m['split'].startswith('blind_')}
    for m in maps.values():
        if sha(FOLDER/m['name'])!=m['sha']:raise ValueError('TMX mismatch')
    for k,v in lock['models'].items():
        if sha(root/(k+'.bin'))!=v:raise ValueError('Weight mismatch')
    pairs=defaultdict(dict);exclude=set()
    for r in rs:
        j=p['jobs'][r['index']]
        m=maps[r['map']]
        policies=[POLICIES['v111'],POLICIES[r['opp']]]
        if r['side']:policies.reverse()
        if (r['seed']!=SEED+m['id'] or r['opp'] not in OPP or j['match']['map']!='maps/skirmish/'+m['name']
             or j['match']['policies']!=policies or r['team']!=[0,m['seat']][r['side']]
             or any(r[k]!=m[k] for k in ('family','style','split','seat')) or j['match']['seconds']!=3600
             or j['match']['income']!=2.5 or r['arm'] not in [BASE,lock['arm']] or r['side'] not in (0,1)):
            raise ValueError('Unexpected fixture')
        if r['arm'] in pairs[tag(r)]:raise ValueError('duplicate')
        pairs[tag(r)][r['arm']]=r
        if not r['verified']:exclude.add(r['family'])
    if len(pairs)!=320 or any(len(v)!=2 for v in pairs.values()):raise ValueError('Missing match')
    kept=[(v[lock['arm']],v[BASE]) for v in pairs.values() if v[BASE]['family'] not in exclude]
    result=dict(lock=sha(LOCK),report=sha(root/'report.json'),excluded=sorted(exclude),arm=lock['arm'],scores={})
    for t in [900,1800,3600]:
        stats={}
        for opponent in OPP:
            for label,part in GROUPS.items():
                rows=[(a,b)for a,b in kept if a['opp']==opponent and (part is None or a['split']==part)]
                q=group(rows,t)
                stats[opponent+'_'+label]=q
                print(t,opponent,label,q['candidate'],q['reference'],[round(s,3)for s in q['direct']],flush=True)
        result['scores'][t]=stats
    primary=result['scores'][1800]
    result['main_test']=all(primary[f'{r}_all']['families']>=20 and primary[f'{r}_all']['direct'][0]>=.55
                            and primary[f'{r}_all']['direct'][1]>.50 and primary[f'{r}_all']['changed']>0 for r in OPP)
    result['regression_test']=all(x['paired_delta'][1]>=-.05 and x['open_delta']<=.03 for x in primary.values())
    result['passed']=result['main_test'] and result['regression_test']
    arena.write(root/'gate.json',result)
    print('Screen',result['passed'])


if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('task',choices=['freeze','evaluate'])
    if a.parse_args().task=='freeze':freeze()
    else:evaluate()
