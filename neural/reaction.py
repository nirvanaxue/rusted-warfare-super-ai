"""Compare where active groups went, separate returning waves and evaluate real outbound events."""
from collections import Counter,defaultdict
from argparse import ArgumentParser
import statistics
from .fieldstats import ARENA,arena,load_batch,log,frames,tag,TYPES,SCORE,re


def one(name,row):
    s=log(name,row)
    side=row['team']
    starts={}
    windows={}
    lost=0
    opportunities=[]
    launches=[]
    changes=[]
    for line in s.splitlines():
        if not line.startswith(('SORTIE ','RETURN ','RELEASE ','RESPONSE ','REBUILD ','REFORM ','POSTURE ')):continue
        fields=line.split()
        if int(fields[1])!=side:continue
        h=fields[0]
        if h=='SORTIE':
            _,_,tick,role,size,cost,x,y,quiet=fields
            event=dict(tick=int(tick),role=role,size=int(size),cost=int(cost),quiet=int(quiet),
                       recovery=int(quiet)<3800,reason='cut')
            starts[int(tick)]=event
            launches.append(event)
        elif h=='RETURN':
            _,_,tick,why,duration,damage,arrived=fields
            event=starts[int(tick)-int(duration)]
            event.update(reason=why,duration=int(duration),damage=int(damage),arrived=arrived=='true')
        elif h=='RELEASE':
            _,_,tick,n,power,towers=fields
            window=dict(tick=int(tick),survivors=int(n),power=int(power),towers=int(towers),status='cut')
            opportunities.append(window)
            windows[int(tick)]=window
        elif h=='RESPONSE':
            _,_,start,end,cause,size,crossed,fought,first,hit=fields
            window=windows[int(start)]
            window.update(status=cause,crossed=int(crossed),fought=int(fought),duration=int(end)-int(start))
            if int(first)>0:window['launch_s']=round((int(first)-int(start))/60,1)
            if int(hit)>0:window['contact_s']=round((int(hit)-int(start))/60,1)
        elif h=='REBUILD':lost+=1
        elif h=='REFORM':changes.append(int(fields[2]))
    return dict(index=row['index'],map=row['map'],side=row['side'],opp=row['opp'],arm=row['arm'],outcome=row['outcome'],
                seconds=round(row['ticks']/60,2),reserve_shortage=lost,rebuild=changes,
                opportunities=opportunities,launches=launches)


def summarize(rows):
    starts=[e for r in rows for e in r['launches']]
    done=[e for e in starts if e['reason']!='cut']
    waves=[w for r in rows for w in r['opportunities']]
    eligible=[e for e in waves if e['status']=='observed']
    pushing=[e for e in eligible if e.get('crossed',0)>=2]
    battle=[e for e in pushing if e['fought']>0]
    return dict(games=len(rows),results=Counter(r['outcome'] for r in rows),
                shortages=sum(r['reserve_shortage'] for r in rows),reform=sum(len(r['rebuild']) for r in rows),
                windows=len(waves),observed90=len(eligible),pushed90=len(pushing),hit90=len(battle),
                median_launch_s=statistics.median(e['launch_s'] for e in pushing) if pushing else None,
                window_ends=Counter(e['status'] for e in waves),sorties=len(starts),games_with_sortie=sum(bool(r['launches']) for r in rows),
                end_reasons=Counter(e['reason'] for e in starts),
                group_damage=sum(e['damage'] for e in done),arrived=sum(e['arrived'] for e in done),
                reached_or_damaged=sum(e['arrived'] or e['damage']>0 for e in done),
                damaged=sum(e['damage']>0 for e in done),monitored=len(done))


def check(name,partial=False):
    p,rs=load_batch(name,partial)
    groups=defaultdict(list)
    for row in rs:
        if row['verified']: groups[row['arm']].append(one(name,row))
    stats={arm:summarize(g) for arm,g in groups.items()}
    for k,v in stats.items():print(k,v)
    if not partial:arena.write(ARENA/name/'response.json',dict(stats=stats,by_arm=groups))
    return stats


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('name')
    p.add_argument('--partial',action='store_true')
    a=p.parse_args()
    check(a.name,a.partial)
