"""Link each disconnected dispatch to its target pool and later verified observations."""
import argparse
from collections import Counter,defaultdict
import statistics
from .fieldstats import ARENA,arena,load_batch,log,frames,orders,tag,SCORE,bound,re


def trips(text,end):
    output=[]
    open_trips={}
    gains={}
    lost={}
    for l in text.splitlines():
        if not l.startswith('SEA_'):continue
        parts=l.split()
        kind=parts[0]
        if kind not in ('SEA_TRIP','SEA_STOP','SEA_NEAR','SEA_GAIN','SEA_LOST'):continue
        t,u=map(int,parts[1:3])
        if kind=='SEA_TRIP':
            s,d,n=map(int,parts[3:6])
            if u in open_trips:raise ValueError('overlap')
            open_trips[u]=dict(t=t,u=u,s=s,d=d,n=n,near=None,stop=None,reason='censored',complete=None,death=None)
            output.append(open_trips[u])
        elif kind=='SEA_STOP':
            e=open_trips.pop(u)
            if e['s']!=int(parts[3]):raise ValueError('wrong target')
            e['reason']=parts[4];e['stop']=t
        elif kind=='SEA_NEAR':
            e=open_trips[u]
            if e['s']!=int(parts[3]):raise ValueError('wrong arrival')
            e['near']=t
        elif kind=='SEA_GAIN':
            gains[u,t]=None
        else:
            born=t-int(parts[3])
            if (u,born) not in gains:raise ValueError('unknown gain')
            gains[u,born]=t
    for (s,t),died in gains.items():
        # A completion is credited only to the latest matching actual project start within 90 seconds.
        matches=[e for e in output if e['s']==s and e['reason']=='started' and
                 e['complete'] is None and e['stop']<=t<=e['stop']+5400]
        if matches:
            matches[-1].update(complete=t,death=died)
    for e in output:
        e['kept']=None
        if e['complete'] is not None:
            due=e['complete']+5400
            if e['death'] is not None and e['death']<=due:e['kept']=False
            elif end>=due+150:e['kept']=True
    return output,gains


def measure(name,r):
    s=log(name,r)
    groups=re.findall(r'^SEA_MAP (\d+) (\d+) (\d+) (\d+) ([\d.E\-]+) (\d+) ([-\d.E]+)',s,re.M)
    if len(groups)!=1:raise ValueError((name,r['index'],'survey count'))
    side,pools,remote,coast,water,access,span=groups[0]
    if int(side)!=r['team']:raise ValueError('seat')
    es=[list(map(int,line.split()[1:])) for line in s.splitlines() if line.startswith('SEA_E ')]
    if not es or any(e[0]!=25+i*150 for i,e in enumerate(es)):raise ValueError('telemetry timing')
    first=lambda k:next((r[0] for r in es if r[k]),None)
    attempts,gains=trips(s,r['ticks'])
    count=Counter(e['reason'] for e in attempts)
    get=lambda sec,col:es[(60*sec-25)//150][col] if len(es)>(60*sec-25)//150 else None
    launches=[(int(t),u)for t,u in re.findall('^SEA_SHIP (\\d+) (\\w+)',s,re.M)]
    paid=list(orders(s))
    return dict(index=r['index'],map=r['map'],side=r['side'],opponent=r['opp'],arm=r['arm'],outcome=r['outcome'],
                pool=int(pools),remote=int(remote),coast=int(coast),water=float(water),access=int(access),span=float(span),
                dock=first(5),ship=first(6),engineer=first(4),arrival=next((e['near'] for e in attempts if e['near']),None),
                away=first(2),ship_types=Counter(k for t,k in launches),first_hull=launches[0][1] if launches else None,
                dock_order=next((t for t,k,i,event,u,x,y in paid if event=='build' and u=='seaFactory'),None),
                trips=len(attempts),arrived=sum(e['near'] is not None for e in attempts),started=count['started'],
                complete=sum(e['complete'] is not None for e in attempts),kept=sum(e['kept'] is True for e in attempts),
                early_loss=sum(e['kept'] is False for e in attempts),gain=len(gains),lost=sum(v is not None for v in gains.values()),
                blocked=count['risk'],expired=count['expired'],occupied=count['occupied'],worker_loss=count['lost'],
                away240=get(240,2),away360=get(360,2),max_away=max(e[2] for e in es),away_end=es[-1][2],
                income360=(get(360,1)+get(360,2)) if get(360,1)!=None else None,
                clock=r['ticks'],shore_time=round(sum(e[2] for e in es)*2.5,2))


def group(sub):
    ans=dict(n=len(sub),outcomes=Counter(r['outcome'] for r in sub))
    for k in ('dock_order','dock','ship','engineer','arrival','away'):
        samples=[r[k]/60 for r in sub if r[k]!=None]
        ans[k]=[len(samples),round(statistics.median(samples),1) if samples else None]
    for k in ('trips','arrived','started','complete','kept','early_loss','gain','lost','blocked','expired','occupied','worker_loss'):
        ans[k]=sum(r[k] for r in sub)
    for k in ('away240','away360','max_away','income360'):
        vals=[r[k] for r in sub if r[k]!=None]
        ans[k]=round(statistics.mean(vals),3) if vals else None
    return ans


def audit(name,partial=False):
    plan,rows=load_batch(name,partial)
    data=[measure(name,r) for r in rows if r['verified']]
    summary={}
    for role in sorted(set(q['arm'] for q in data)):
        sub=[r for r in data if r['arm']==role]
        results={'all':group(sub)}
        for label,z in [('offshore',[r for r in sub if r['remote']>0]),('land',[r for r in sub if r['water']<.02])]:
            if z:results[label]=group(z)
        if 'style' in rows[0]:
            for style in set(r['style'] for r in rows):
                items=[r for r in sub if plan['jobs'][r['index']]['style']==style]
                if items:results[style]=group(items)
        summary[role]=results
        g=results['all']
        print(role,len(sub),g['outcomes'],'ship',g['ship'],'eng',g['engineer'],'away',g['away'],
              'funnel',[g[k] for k in ('trips','arrived','started','complete','kept','early_loss')],'6min',g['away360'])
    if not partial:arena.write(ARENA/name/'sea.json',dict(rows=data,summary=summary))
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('names',nargs='+')
    parser.add_argument('--partial',action='store_true')
    a=parser.parse_args()
    for name in a.names:print(name);audit(name,a.partial)
