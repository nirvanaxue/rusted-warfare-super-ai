"""Matched outcomes, economy, force mix and actual firing opportunity on native simulations."""
from __future__ import annotations
from collections import Counter,defaultdict
from statistics import mean,median
from pathlib import Path
import argparse,math,json,re
from ..fieldstats import ARENA,arena,load_batch,log,sha,tag
from ..field import RELEASE21
from ..town.score import compare
from .data import parse,FIELDS
from .schedule import key

def label(s):return s.removeprefix(RELEASE21).replace('+sea','+').lstrip('+') or 'base'
def avg(seq):return round(mean(seq),3) if seq else None
def avgrow(q):return {k:avg([v[k]for v in q])for k in q[0]} if q else {}
def score(n,r):
    text=log(n,r)
    team=r['team'];foe=r['seat'] if team==0 else 0
    z,mix,_=parse(text,team)
    enemy,_,_=parse(text,foe)
    shift=60*r.get('stage',0)
    if shift:z,mix,enemy=({t-shift:v for t,v in d.items()}for d in (z,mix,enemy))
    if not z or not enemy:raise ValueError('missing telemetry '+str(r['index']))
    initial=r.get('stage',0)
    def first_down(rows):
        return next((round((t-25)/60,1) for t,q in rows.items() if not q['hq']),None)
    pulses=[q for q in text.splitlines() if q.startswith(f'PULSE {team} ')]
    dealt=sum(int(q.split()[19]) for q in pulses)
    taken=sum(int(q.split()[18]) for q in pulses)
    # The native damage counter excludes some units lost between samples. Keep these separate.
    offsets=[a+25 for a in range(0,len(z)*300,300)]
    if list(z)!=offsets or list(z)!=list(enemy):raise ValueError('incomplete sample series '+str(r['index']))
    checkpoints={}
    for minute in (3,5,6,8,10,12,15,18,20,25,30,35,40,45,60,90,120):
        t=minute*3600+25
        if t not in z:continue
        snap=dict(z[t])
        snap['elapsed']=minute
        snap['opponent_value']=enemy[t]['health_value']
        snap['opponent_income']=enemy[t]['income']
        snap['opponent_hq']=enemy[t]['hq']
        snap['opponent_plants']=enemy[t]['plants']
        snap['income_last120']=avg([z[l]['income']for l in range(t-23*300,t+300,300)])
        snap['engaging_last120']=avg([z[l]['engaging']for l in range(t-23*300,t+300,300)])
        checkpoints[str(minute)]={'v':snap,'mix':mix.get(t,{})}
    checks=['X_FOCUS','X_BREAK','X_BUY','X_PROB','TOWN_RESERVE','TOWN_UP','X_ARC','X_DROP','X_DAMAGE','X_DETAIL','X_ASSAULT',
            'X_TARGET','X_END','X_LINE','X_STOCK','X_WEAK','X_ARM','X_EXPAND','X_SCOUT']
    events={k:len(re.findall(rf'^{k} {team} ',text,re.M))for k in checks}
    events['LATE_CONTACT']=len(re.findall(r'^LATE_CONTACT ',text,re.M))
    metrics={k:max(a[k] for a in z.values())for k in ['income','army','value','strike','ground','power','hp','health_value',
            'heavy','engaging','plants','mines','cover','air','posts','aa','armed_missiles'] if k in FIELDS}
    sustained=[t for t,q in z.items() if t+shift>=36025 and q['army']>=6]
    def quiet():
        longest=0;now=0
        for t,q in z.items():
            if t+shift>=36025 and q['strike']>=10000 and q['engaging']==0:now+=5
            else:now=0
            longest=max(longest,now)
        return longest
    builds=Counter(x.split()[4]for x in text.splitlines()if x.startswith(f'X_BUY {team} '))
    last=list(z.values())[-1]
    return dict(idx=r['index'],arm=label(r['arm']),map=r['map'],side=r['side'],seat=r['seat'],seed=r['seed'],opp=r['opp'],
            outcome=r['outcome'],stage=initial,time=round(r['ticks']/60,2),peak=metrics,minutes=checkpoints,
            final=last,opponent_final=list(enemy.values())[-1],hq_down=first_down(enemy),own_down=first_down(z),
            activity_seconds=len(sustained)*5,quiet=quiet(),events=events,buys=builds,
            sampled_damage=dealt,sampled_taken=taken,
            exposed=sum(1 for t in sustained if z[t]['engaging']>0),
            exposed_value=sum(z[t]['engaging'] for t in sustained),field_value=sum(z[t]['value']for t in sustained))

def summary(rows):
    if not rows:return {}
    e=Counter()
    bought=Counter()
    for q in rows:e.update(q['events']);bought.update(q['buys'])
    won=[r for r in rows if r['outcome']=='win']
    return dict(games=len(rows),outcomes=Counter(r['outcome'] for r in rows),peak=avgrow([q['peak']for q in rows]),
            mean_end=avg([q['time']for q in rows]),mean_win=avg([q['time']for q in won]),
            events=e,orders=bought,hq_fell=sum(r['hq_down']!=None for r in rows),
            own_fell=sum(r['own_down']!=None for r in rows),max_quiet=max(q['quiet']for q in rows),
            fought=sum(q['exposed'] for q in rows),after10_samples=sum(q['activity_seconds']//5 for q in rows),
            value_with_target=sum(q['exposed_value']for q in rows),value_active=sum(q['field_value']for q in rows),
            sampled_damage=sum(q['sampled_damage']for q in rows),sampled_taken=sum(q['sampled_taken']for q in rows))

def matched(pairs,scored,end,draws):
    def sides(q,i):return [scored[row[i]['index']] for row in q]
    common={}
    for k in ('3','5','6','8','10','12','15','18','20','25','30','35','40','45','60','90','120'):
        if int(k)*60>end:continue
        eligible=[row for row in pairs if all(k in scored[v['index']]['minutes'] for v in row)]
        if not eligible:continue
        def desc(j):
            h=[v['minutes'][k]for v in sides(eligible,j)]
            units=Counter()
            for v in h:units.update(v['mix'])
            return dict(mean=avgrow([v['v']for v in h]),units=units)
        common[k]=dict(n=len(eligible),old=desc(1),new=desc(0))
    both=[(scored[a['index']]['time'],scored[b['index']]['time'])for a,b in pairs if a['outcome']==b['outcome']=='win']
    return dict(times={str(t):compare(pairs,t,draws)for t in sorted(set([min(1200,end),min(1800,end),end]))},
         checkpoints=common,both_won=dict(n=len(both),old=avg([z[1]for z in both]),new=avg([z[0]for z in both])))

def run(batch,partial=False,draws=1000):
    n='town_x_'+batch
    p,r=load_batch(n,partial=partial)
    if not r or any(not v['verified'] for v in r):raise ValueError('No verified matches')
    end=p['jobs'][0]['match']['seconds']
    path=ARENA/n
    box=path/'fieldmetrics.json'
    sig=sha(Path(__file__))+sha(Path(__file__).with_name('data.py'))
    rec=sha(path/'report.json') if not partial else None
    cached=arena.read(box) if box.exists() and not partial else {}
    if cached and cached['sources']==sig and cached['report']==rec:scored={z['idx']:z for z in cached['rows']}
    else:scored={q['index']:score(n,q) for q in r}
    arms=sorted(set(v['arm']for v in r))
    old={tag(v):v for v in r if v['arm']==RELEASE21}
    report=dict(sources=sig,report=rec,end=end,groups={},contrasts={},rows=list(scored.values()))
    for a in arms:
        subset=[v for v in r if v['arm']==a]
        k=label(a)
        v=summary([scored[q['index']] for q in subset])
        report['groups'][k]=v
        print(batch,k,dict(v['outcomes']),'peaks',*[v['peak'][j]for j in ('income','health_value','ground','engaging')],
              'events',[(c,d)for c,d in v['events'].items()if d and c.startswith('X_')],flush=True)
        if a==RELEASE21 or not old:continue
        pairs=[(q,old[tag(q)]) for q in subset if tag(q) in old]
        if not partial and (len(pairs)!=len(subset) or len(pairs)!=len(old) or len(set(tag(q)for q in subset))!=len(old)):
            raise ValueError('unbalanced fixture')
        if not pairs:continue
        if any(p['jobs'][x['index']]['match']!=p['jobs'][y['index']]['match']for x,y in pairs):raise ValueError('unpaired')
        test=matched(pairs,scored,end,draws)
        report['contrasts'][k]=test
        for m in ['8','12','15','20','30']:
            if m not in test['checkpoints']:continue
            chk=test['checkpoints'][m]
            first,last=[chk[j]['mean']for j in ['old','new']]
            print(m,chk['n'],*[round(last[j]-first[j]) for j in ['income','health_value','strike','ground','cover','engaging_last120']])
    if not partial:arena.write(box,report)
    return report
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('names',nargs='+');p.add_argument('--partial',action='store_true')
    p.add_argument('--draws',type=int,default=1000)
    a=p.parse_args()
    for n in a.names:run(n,a.partial,a.draws)
