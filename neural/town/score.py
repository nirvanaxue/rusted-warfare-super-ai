"""Within-room contrasts. Additional matches from the same family are kept together."""
from __future__ import annotations
from collections import Counter,defaultdict
from functools import lru_cache
from statistics import mean, median
from pathlib import Path
import argparse
import random
import math
import re
from ..fieldstats import ARENA,load_batch,log,tag,sha,arena
from ..field import RELEASE20
from ..field_gate import at

FIELDS=("team tick mines workers fabs top forward air land aidle lidle aa gun repair shield aa2 gun2 "
        "army cover attack wings armor cash built pair inside threat flyers").split()
POINTS={'win':1.,'loss':0.,'draw':.5,'open':.5}


def stats(name,r,txt=None,rival=False):
    text=txt or log(name,r)
    team=(r['seat'] if not r['team'] else 0)if rival else r['team']
    a=[dict(zip(FIELDS,map(int,line.split()[1:]),strict=True))for line in text.splitlines()
       if line.startswith(f'TOWN_STATE {team} ')]
    if not a:raise ValueError((name,r['index'],'telemetry absent'))
    if any(e['tick']!=25+60*r.get('stage',0)+i*900 for i,e in enumerate(a)):raise ValueError('missing sample')
    def peak(k):return max(e[k]for e in a)
    def first(k):return next((round(e['tick']/60,1) for e in a if e[k]>0),None)
    def value(e):return e['aa']+e['gun']+e['repair']+e['shield']
    def pack(xs):
        return dict(mines=xs['mines'],fabs=xs['fabs'],top=xs['top'],forward=xs['forward'],aa=xs['aa'],
                    posts=value(xs),gun=xs['gun'],workers=xs['workers'],army=xs['army'],cover=xs['cover'],
                    armor=xs['armor'],attack=xs['attack'],cash=xs['cash'],air=xs['air'],land=xs['land'])
    peakf=max(e['fabs'] for e in a)
    sorties=[(int(t),f,int(n),int(o)) for t,f,n,o in re.findall(
        rf'^TOWN_OUT {team} (\d+) (true|false) (\d+) (\d+)',text,re.M)]
    returns=[(int(t),f,reason,near=='true',int(score),int(initial))for t,f,reason,near,score,initial in re.findall(
        rf'^TOWN_RETURN {team} (\d+) (true|false) (\w+) (\w+) (\d+) (\d+)',text,re.M)]
    observed=[x for x in a if x['tick']>=36025 and x['mines']+x['fabs']>=3 and x['workers']>0]
    advanced=[e for e in a if e['tick']>=18025 and e['built']>=3]
    resource=[e for e in a if e['fabs']>0]
    num=lambda k:len(re.findall('^'+k+' '+str(team)+' ',text,re.M))
    data=dict(role=r['arm'],slot=team,idx=r['index'],opp=r['opp'],side=r['side'],seat=r['seat'],family=r['family'],
        start=r.get('stage',0),end=pack(a[-1]),signals=num('TOWN_ALARM'),waves=num('TOWN_RESERVE'),
        map=r['map'],split=r['split'],outcome=r['outcome'],seconds=r['ticks']/60,verified=r['verified'],
        commands=r['commands'],cash=peak('cash'),peak_army=peak('army'),peak_attack=peak('attack'),
        peak_ground=peak('armor'),peak_cover=peak('cover'),peak_fab=peakf,peak_t3=peak('top'),peak_forward=peak('forward'),
        peak_post=max(map(value,a)),peak_aa=peak('aa'),peak_gun=peak('gun'),peak_upgrade=max(x['aa2']+x['gun2']for x in a),
        first_aa=first('aa'),first_gun=first('gun'),first_fab=first('fabs'),peak_crew=peak('workers'),
        peak_air=peak('air'),peak_land=peak('land'),exposure=[sum(x['forward']for x in resource),sum(x['fabs']for x in resource)],
        alignment=[sum(x['pair']for x in advanced),sum(x['built']for x in advanced)],
        late_posts=[sum(value(x)for x in observed),len(observed)],
        late_defended=[sum(x['aa']>0 and x['gun']>0 for x in observed),len(observed)],
        late_aa=[sum(x['aa']>0 for x in observed),len(observed)],
        late_idle=[sum(x['aidle']+x['lidle'] for x in observed),sum(x['built']for x in observed)],
        grades=num('TOWN_UP'),plots=num('TOWN_PLOT'),actions=num('TOWN_TRAIN'),aborted=num('TOWN_ABORT'),
        neural=num('TOWN_SCORE'),sorties=len(sorties),ended=len(returns),reached=sum(z[3] for z in returns),
        largest=max([z[2]+z[3]for z in sorties]or [0]),lost=sum(z[2]=='loss'for z in returns),
        checkpoints={str(t):pack(a[t*4]) for t in (2,4,6,8,10,12,15,20,30,40,60,90) if len(a)>t*4})
    return data


def summary(items):
    out=dict(n=len(items),won=Counter(x['outcome'] for x in items))
    if not items:return out
    out['waves']=sum(x.get('waves',0)for x in items)
    out['signals']=sum(x.get('signals',0)for x in items)
    for k in ('peak_army','peak_attack','peak_ground','peak_cover','peak_fab','peak_t3','peak_forward','peak_post','peak_gun','peak_aa',
              'peak_upgrade','peak_crew','peak_air','peak_land','commands','seconds','cash'):
        out[k]=round(mean(x[k] for x in items),3)
    for k in ('exposure','alignment','late_posts','late_defended','late_aa','late_idle'):
        a,b=map(sum,zip(*(x[k]for x in items)))
        out[k]=dict(num=a,den=b,ratio=round(a/b,5)if b else None,eligible=sum(x[k][1]>0 for x in items))
    for k in ('grades','plots','actions','aborted','neural','sorties','ended','reached','lost'):out[k]=sum(x[k]for x in items)
    out['largest']=max(x['largest']for x in items)
    for k in ('first_aa','first_gun','first_fab'):
        vals=[x[k]for x in items if x[k] is not None]
        out[k]=dict(n=len(vals),median=median(vals)if vals else None)
    for minute in ('4','8','12','20','30','60'):
        q=[x['checkpoints'][minute]for x in items if minute in x['checkpoints']]
        if q:out['at'+minute]=dict(n=len(q),**{k:round(mean(row[k]for row in q),3)for k in q[0]})
    return out


def compare(pairs,t,draws=3000):
    if not pairs:raise ValueError('no data')
    by=defaultdict(list)
    new=Counter();base=Counter();switch=Counter()
    for a,b in pairs:
        if tag(a)!=tag(b):raise ValueError('not paired')
        v,u=at(a,t),at(b,t)
        score=POINTS[v];delta=score-POINTS[u]
        by[a['family']].append((score,delta))
        switch['better' if delta>0 else 'worse' if delta<0 else 'same']+=1
        new[v]+=1;base[u]+=1
    def ci(j):
        values=[mean(q[j]for q in val) for val in by.values()]
        rng=random.Random(6228)
        res=sorted(sum(rng.choices(values,k=len(values)))/len(values)for _ in range(draws))
        return [round(v,6) for v in (mean(values),res[int(draws*.025)],res[int(draws*.975)-1])]
    return dict(n=len(pairs),families=len(by),new=new,base=base,delta=ci(1),direct=ci(0),
        different=sum(a['command_sha']!=b['command_sha'] for a,b in pairs),cases=switch,
        unresolved_delta=(new['open']-base['open'])/len(pairs))


def run(name,baseline=RELEASE20):
    p,rs=load_batch(name)
    rows=[];other=[]
    for r in rs:
        if not r['verified']:continue
        s=log(name,r)
        rows.append(stats(name,r,s))
        if r['opp'] in p.get('rival_modes',{}):other.append(stats(name,r,s,True))
    plan={tag(r):r for r in rs if r['verified'] and r['arm']==baseline}
    result=dict(source=sha(ARENA/name/'report.json'),invalid=[r['index'] for r in rs if not r['verified']],groups={})
    for arm in dict.fromkeys(q['role']for q in rows):
        role=[q for q in rows if q['role']==arm]
        snap=summary(role)
        if other:snap['rival']=summary([q for q in other if q['role']==arm])
        if plan:
            pairs=[(r,plan[tag(r)]) for r in rs if r['arm']==arm and r['verified'] and tag(r) in plan]
            if any(p['jobs'][r['index']]['match']!=p['jobs'][old['index']]['match']for r,old in pairs):
                raise ValueError('Mismatched settings')
            snap['endpoint']=compare(pairs,p['jobs'][0]['match']['seconds'])
            snap['primary']=compare(pairs,1800)
        result['groups'][arm]=snap
        print(arm.removeprefix(RELEASE20) or '0.2.0',snap['won'],'mean peaks',*[snap[k] for k in ('peak_post','peak_fab','peak_army')],
              'aligned',snap['alignment']['ratio'],'exposed',snap['exposure']['ratio'],'late both',snap['late_defended']['ratio'],flush=True)
    result.update(rows=rows,opponents=other)
    arena.write(ARENA/name/'metrics.json',result)
    return result


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('names',nargs='+')
    p.add_argument('--base',default=RELEASE20)
    a=p.parse_args()
    for n in a.names:print(n);run(n,a.base)
