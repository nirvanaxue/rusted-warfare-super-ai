"""Audit proposal, revalidation, native order, construction and outcome separately."""
from collections import defaultdict,Counter
import argparse
import statistics
from .fieldstats import ARENA,arena,sha,load_batch,log,frames,orders,events,tag,TYPES,SCORE,re
from .causal import prefix,ro

TERMINAL={'finished','upgraded','lost','actor_gone','not_started','unfinished','producer_gone',
          'queue_empty','pending','not_queued'}


def parse(name,r,receipts):
    s=log(name,r)
    bound={}
    for f,k,u,target,x,y in re.findall(r'^F_BIND (\d+) (\d+) (\d+) (-?\d+) (\S+) (\S+)',s,re.M):
        bound[int(f)+25]=(int(k),int(u),int(target),float(x),float(y))
    proposals={}
    for m in re.finditer(r'^F_OPTIONS (\d+) (\d+) (\d+)',s,re.M):
        tick,mask,pick=map(int,m.groups())
        if mask&(1<<pick)==0 or tick%150!=25: raise ValueError('off-mask choice')
        if pick:
            if bound[tick+25][0]!=pick:raise ValueError('missing binding')
            proposals[tick+25]=pick
    if len(bound)!=len(proposals):raise ValueError('unbound proposal')
    ledger={};stats=defaultdict(Counter)
    native={}
    if receipts:
        replay=arena.job(ARENA/name,r['index'])/'replays/match.replay'
        if sha(replay)!=r['replay']:raise ValueError('stale replay')
        for row in ro.inspect(replay)['commands']:
            if row['team']!=r['team']:continue
            for who in row.get('unit_ids',[]):
                native.setdefault((row['tick'],who),[]).append(row)
    issued=Counter((tick,k,u) for tick,k,u,*_ in orders(s))
    for t,k,u,ok in events(s):
        if t not in proposals or proposals.pop(t)!=k or bound[t][1]!=u:
            raise ValueError('invalid execution')
        out=stats[TYPES[k]]
        if not ok:
            out['rejected']+=1
            continue
        out['accepted']+=1
        if not issued[t,k,u] and k!=10:raise ValueError((name,r['index'],t,k,u,'unrecorded action'))
        ledger[t,k,u]=[]
        if receipts:
            rows=native.get((t,u),[])
            if k in (11,12,13):
                matches=[a for a in rows if a['order']=='build' and
                         all(abs(z-b)<1 for z,b in zip(a['waypoint'],bound[t][3:]))]
            elif k==16:matches=[a for a in rows if a['order']=='repair' and a['waypoint_target_id']==bound[t][2]]
            elif k==10:matches=[a for a in rows if a['order'] in ('build','move','attackMove')]
            else:matches=[a for a in rows if a['action_id']!='-1']
            out['native_ok' if matches else 'native_missing']+=1
    for t,k in proposals.items():
        if r['ticks']>t:raise ValueError('no receipt')
        stats[TYPES[k]]['cut']+=1
    for t,k,u,now,status,site in re.findall(r'^F_STATUS (\d+) (\d+) (\d+) (\d+) (\w+) (-?\d+)',s,re.M):
        key=int(t),int(k),int(u)
        if int(now)<=int(t) or key not in ledger or any(x in TERMINAL for x in ledger[key]):
            raise ValueError('bad followup')
        ledger[key].append(status)
        stats[TYPES[int(k)]][status]+=1
    for (t,k,u),seq in ledger.items():
        if not any(x in TERMINAL for x in seq):stats[TYPES[k]]['unresolved']+=1
    return stats


def audit(name,receipts=False):
    plan,rows=load_batch(name)
    results=defaultdict(lambda:defaultdict(Counter))
    for r in rows:
        if r['verified']:
            measures=parse(name,r,receipts)
            for label,count in measures.items():results[r['arm']][label].update(count)
    for arm,role in results.items():
        total=Counter()
        for x in role.values():total.update(x)
        print(name,arm,dict(total),flush=True)
    arena.write(ARENA/name/('orders.json' if receipts else 'settled.json'),results)


def causal(base,name):
    bp,br=load_batch(base)
    p,rs=load_batch(name)
    if p['engine']!=bp['engine']:raise ValueError('Different builds')
    index={tag(r):r for r in br if r['arm']=='observe' and r['verified']}
    rows=[]
    for r in rs:
        if not r['verified'] or tag(r) not in index:continue
        ref=index[tag(r)]
        if p['jobs'][r['index']]['match']!=bp['jobs'][ref['index']]['match']:raise ValueError('Different room')
        txt=log(name,r)
        proposals=[e for e in events(txt) if e[3]]
        if not proposals:
            if r['command_sha']!=ref['command_sha']:raise ValueError('Unexplained divergence')
            continue
        if len(proposals)!=1:raise ValueError('Multiple orders changed')
        t,k,u,accepted=proposals[0]
        first=arena.job(ARENA/name,r['index'])/'replays/match.replay'
        other=arena.job(ARENA/base,ref['index'])/'replays/match.replay'
        n,digest=prefix(first,t)
        match=(n,digest)==prefix(other,t)
        before=frames(log(base,ref));after=frames(txt)
        frame=(t-50)//150
        if not match or before[:frame+1]!=after[:frame+1]:raise ValueError(('different prefix',r['index']))
        changes={}
        for seconds in (10,30,90):
            j=frame+seconds*60//150
            if j>=min(len(before),len(after)):continue
            a=before[j][1];z=after[j][1]
            changes[seconds]={k:round((z[i]-a[i])*scale,3) for k,i,scale in
                 [('workers',4,5),('completed_mines',6,6),('cash_clipped',2,4000),('asset_estimate',3,40000),
                  ('idle_builders',5,5),('visible_mines',26,12),('air_cover',13,5),('defended',15,4)]}
        rows.append(dict(map=r['map'],side=r['side'],opp=r['opp'],arm=r['arm'],trigger_tick=t,
                        action=TYPES[k],prefix=n,baseline=ref['outcome'],new=r['outcome'],changes=changes))
    result={}
    for arm in sorted({r['arm'] for r in rows}):
        group=[r for r in rows if r['arm']==arm]
        delta=Counter(SCORE[r['new']]-SCORE[r['baseline']] for r in group)
        result[arm]=dict(triggered=len(group),better=sum(v for k,v in delta.items() if k>0),
                         worse=sum(v for k,v in delta.items() if k<0),same=delta[0],averages={})
        for seconds in (10,30,90):
            snapshots=[r['changes'][seconds] for r in group if seconds in r['changes']]
            if snapshots:
                result[arm]['averages'][seconds]=dict(n=len(snapshots),
                  **{k:round(statistics.mean(a[k] for a in snapshots),3) for k in snapshots[0]})
        print(arm,len(group),delta)
    arena.write(ARENA/name/'causal.json',dict(summary=result,matched=rows))


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('--receipts',action='store_true')
    p.add_argument('--baseline')
    a=p.parse_args()
    audit(a.name,a.receipts)
    if a.baseline:causal(a.baseline,a.name)
