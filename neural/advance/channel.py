"""Reproduce the map manifest and audit matched coastal policy runs. No private replay required."""
from __future__ import annotations
import argparse
import collections
import random
import statistics
from . import worlds
from .schedule import ARENA, arena, sha, key

FAMILIES=('harbor','open','shoals','ridge','inland_sea','fortress',
          'bays','causeways','gulch','shoals','honeycomb','harbor')
MANIFEST=ARENA/'x_channel_eval.json'
LOCK=ARENA.parent/'branch/dir25.lock.json'
CONFIRM=ARENA/'x_channel_guard.json'
FINAL=ARENA.parent/'branch/dir25f.lock.json'
RESERVE=('harbor','ridge','shoals','open','inland_sea','bays','fortress','causeways','gulch','harbor')
CHECK=('bays','open','harbor','ridge','shoals','causeways','inland_sea','spiral','honeycomb','bays')

def layouts():
    worlds.NAMES['channel_eval']=(41800,FAMILIES)
    rows=[worlds.generate('channel_eval',k,v) for k in range(len(FAMILIES)) for v in (0,1)]
    if len({row['sha'] for row in rows})!=24:raise ValueError('duplicate terrain')
    worlds.write('channel_eval',rows)
    worlds.NAMES['channel_guard']=(44200,RESERVE)
    fresh=[worlds.generate('channel_guard',k,0)for k in range(len(RESERVE))]
    if len({r['sha']for r in fresh+rows})!=34:raise ValueError('overlap')
    worlds.write('channel_guard',fresh)
    worlds.NAMES['channel_final']=(47100,CHECK)
    test=[worlds.generate('channel_final',k,0)for k in range(len(CHECK))]
    if len({r['sha']for r in fresh+rows+test})!=44:raise ValueError('overlap')
    worlds.write('channel_final',test)

def load(label):
    path=ARENA/('town_x_'+label)
    rows=[arena.read(f)for f in sorted(path.glob('match-*/audit.json'))]
    if any(not r['verified'] for r in rows):raise ValueError('invalid replay')
    return rows

def sample(label,r):
    file=ARENA/('town_x_'+label)/('match-%04d'%r['index'])/'engine.log'
    prefix='X_WORKS %d '%r['team']
    orders='B_CHANNEL %d '%r['team']
    events=set()
    first={}
    with file.open(encoding='utf8',errors='ignore')as stream:
        for line in stream:
            if line.startswith(orders):
                events.add(line.split()[3])
            if line.startswith(prefix):
                _,_,t,*items=line.split()
                for item in items:
                    name,x,y,level,hp=item.split(':')
                    if name=='seaFactory':name+='T'+level
                    if name in ('seaFactoryT2','c_turret_t3_gun','extractorT3_overclocked','fabricatorT1','builderShip'):
                        first.setdefault(name,int(t)//60)
    return events,first

def summarize(rows):
    c=collections.Counter(r['outcome'] for r in rows)
    return {k:c[k]for k in ('win','loss','timeout')}

def compare(old,new,expected,manifest=False):
    def join(r):return r['map'],r['seed'],r['opp'],r['side'],r['team']
    locks={'B17': 'dir25g', 'B19':'dir25h', 'B20':'dir25i'}
    locked=arena.read(ARENA.parent/'branch'/(locks[new[-3:]]+'.lock.json') if new[-3:] in locks else
                      FINAL if new.endswith('B16') else LOCK)
    recipe=key(locked['policy'])
    a=load(old);b=load(new)
    mixed=old.startswith(('dirConfirm','dirFinal'))
    if mixed:
        a=[r for r in a if r['arm']!=recipe]
        b=[r for r in b if r['arm']==recipe]
    if len(a)!=expected or len(b)!=expected:raise ValueError('missing games')
    first={join(r):r for r in a}
    if len(first)!=expected or set(first)!={join(r)for r in b}:raise ValueError('unpaired games')
    if not all(r['arm']==key(locked['policy']) and first[join(r)]['arm']==key(locked['policy'].split('+Coast')[0])for r in b):
        raise ValueError('wrong arms')
    if arena.read(ARENA/('town_x_'+new)/'plan.json')['engine']!=locked['engine']:raise ValueError('wrong engine')
    score={'win':1,'loss':0,'timeout':.5}
    output=dict(pairs=expected,prior=summarize(a),current=summarize(b))
    diffs=collections.defaultdict(list)
    effects=collections.Counter()
    finished=collections.Counter()
    for r in b:
        delta=score[r['outcome']]-score[first[join(r)]['outcome']]
        diffs[r['family'] if manifest else r['map']].append(delta)
        events,sites=sample(new,r)
        effects.update(sorted(events));finished.update(sorted(sites))
    output['orders_in_games']=dict(effects)
    output['completed_in_games']=dict(finished)
    output['improved_equal_worse']=[sum((d>0)-(d<0)==k for group in diffs.values()for d in group)for k in (1,0,-1)]
    if manifest:
        source=ARENA/'x_channel_final.json' if old.startswith('dirFinal') else CONFIRM if mixed else MANIFEST
        if sha(source)!=locked['manifest']:raise ValueError('manifest changed')
        rows=arena.read(source)
        if set(q['map']for q in b)!={q['id']for q in rows}:raise ValueError('layout mismatch')
        count,per=(len(RESERVE),2) if mixed else (len(FAMILIES),4)
        if len(diffs)!=count or any(len(v)!=per for v in diffs.values()):raise ValueError('family mismatch')
        for land in ('water','land'):
            ids={q['id']for q in rows if q['terrain']==land}
            output[land]={k:summarize([q for q in data if q['map'] in ids]) for k,data in [('prior',a),('current',b)]}
        rng=random.Random(83391)
        means=[statistics.mean(v) for v in diffs.values()]
        boot=sorted(sum(rng.choices(means,k=len(means)))/len(means)for _ in range(10000))
        output['paired_score_delta']=round(statistics.mean(means),4)
        output['family_bootstrap_95']=[round(boot[i],4)for i in (249,9749)]
    else:
        output['maps']={str(m):[summarize([r for r in data if r['map']==m])for data in (a,b)]for m in sorted(diffs)}
    return output

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('mode',choices=['layouts','report'])
    args=parser.parse_args()
    if args.mode=='layouts':layouts()
    else:
        result={'development':compare('dirOld','dirDevB20',32),
                'limited_response':compare('dirFinalB19','dirFinalB20',20,True),
                'preliminary':compare('dirOld','dirDevB19',32),
                'final':compare('dirFinalB19','dirFinalB19',20,True),
                'before_second_yard':compare('dirOld','dirDevB17',32),
                'before_gate':compare('dirOld','dirDevB16',32),
                'prior_to_blockade':compare('dirEvalB10','dirEvalB14',48,True),
                'evaluation':compare('dirConfirmB16','dirConfirmB16',20,True),
                'regression':compare('dirConfirmB16','dirConfirmB17',20,True)}
        arena.write(ARENA/'x_channel_results.json',result)
        print(result)
