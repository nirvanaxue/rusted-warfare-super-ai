"""Offline engagement and mobility diagnostics. The two observation streams are never joined in the agent."""
from __future__ import annotations
from argparse import ArgumentParser
from collections import Counter,defaultdict
import statistics
from .fieldstats import ARENA,arena,load_batch,log,tag
from .causal import prefix

COLUMNS=('side tick army strike land air navy power mines workers towers building idle moving '
         'outward remote orders damage dealt hits gone travel assets cash').split()


def pulses(text):
    sides=defaultdict(list)
    for line in text.splitlines():
        if not line.startswith('PULSE '):continue
        row=dict(zip(COLUMNS,map(int,line.split()[1:]),strict=True))
        previous=sides[row['side']]
        if previous and row['tick']-previous[-1]['tick']!=300:raise ValueError('noncontiguous pulse')
        previous.append(row)
    return dict(sides)


def totals(rows):
    def total(key):return sum(x[key] for x in rows)
    def avg(key):return round(total(key)/max(1,len(rows)),1)
    if not rows:return {}
    return dict(frames=len(rows),taken=total('damage'),dealt=total('dealt'),hits=total('hits'),
                combat_samples=sum(int(x['damage']>0 or x['dealt']>0 or x['hits']>0) for x in rows),
                outward_samples=sum(int(x['outward']>=max(1,min(3,.17*x['strike']))) for x in rows),
                moving=round(total('moving')/max(1,total('army')),4),force=avg('strike'),defenses=avg('towers'),
                idle=round(total('idle')/max(1,total('army')),4),assets=rows[-1]['assets']-rows[0]['assets'],
                construction=sum(x['building']>0 for x in rows),bank=rows[-1]['cash'])


def diagnose(a,b):
    if not a or not b:return 'unobserved'
    if sum(x['dealt'] for x in (a,b))>=200 or sum(x['taken'] for x in (a,b))>=200 or max(a['combat_samples'],b['combat_samples'])>=2:
        return 'fighting'
    if a['combat_samples']+b['combat_samples']>0:return 'sporadic'
    if max(a['outward_samples'],b['outward_samples'])>=3:return 'advancing'
    if max(a['moving'],b['moving'])>.08:return 'maneuver'
    if max(a['construction'],b['construction'])>0 or max(a['assets'],b['assets'])>0:return 'developing'
    return 'quiet'


def dry_spells(series):
    best=0
    length=0
    both=0
    flat=0
    for a,b in zip(*series):
        if any(r['dealt'] or r['damage'] or r['hits'] for r in (a,b)):
            length=flat=0
            continue
        length+=5
        best=max(length,best)
        if any(r['outward']>0 or r['moving']>max(0,.08*r['army']) or r['building']>0 for r in (a,b)):
            flat=0
        else:flat+=5
        both=max(both,flat)
    return best,both


def missed(series):
    """Only flag sustained, defended opportunity windows. Presence alone does not prove an attack could win."""
    spans=[]
    for i in range(17,len(series)):
        recent=series[i-17:i+1]
        if sum(x['strike']>=3 and x['towers']>=2 for x in recent)<15:continue
        if sum(x['dealt'] for x in recent)>=150 or sum(x['damage'] for x in recent)>=200:continue
        if sum(x['outward']>=2 for x in recent)>1:continue
        if sum(x['remote'] for x in recent)>.55*sum(x['army'] for x in recent):continue
        start=recent[0]['tick']//60
        end=series[i]['tick']//60
        if spans and spans[-1][1]+5>=start:spans[-1][1]=end
        else:spans.append([start,end])
    return spans


def analyze(name,prior=False):
    p,rows=load_batch(name)
    source={}
    if prior:
        for n in ('intent_dev','positioning'):
            for z in load_batch(n)[1]:
                if n=='intent_dev' and z['arm']!='observe' or n=='positioning' and z['arm'] not in ('net0','net1'):continue
                source[tag(z),z['arm']]=n,z
    audit=[]
    for r in rows:
        if not r['verified']:continue
        txt=log(name,r)
        series=pulses(txt)
        own=series.get(r['team'],[])
        opp=series.get(0 if r['team'] else r['seat'],[])
        if not own or not opp:raise ValueError(('missing team',name,r['index'],list(series)))
        if any(a['tick']!=b['tick'] for a,b in zip(own,opp)):raise ValueError('clock mismatch')
        dry,still=dry_spells((own,opp))
        gaps=missed(own)
        row=dict(index=r['index'],arm=r['arm'],map=r['map'],side=r['side'],opponent=r['opp'],end=r['outcome'],
                 seconds=r['ticks']/60,max_no_battle=dry,max_both_still=still,opportunities=gaps,checkpoints={})
        if prior:
            n,z=source[tag(r),r['arm']]
            row['prefix']=prefix(arena.job(ARENA/name,r['index'])/'replays/match.replay',54000)==prefix(
                          arena.job(ARENA/n,z['index'])/'replays/match.replay',54000)
        for seconds in (900,1800,2700,3600,5400,7200):
            if seconds>p['jobs'][r['index']]['match']['seconds']:continue
            if r['ticks']<seconds*60 or r['ticks']==seconds*60 and r['outcome']!='timeout':continue
            slices=[[e for e in part if (seconds-120)*60<=e['tick']<seconds*60] for part in (own,opp)]
            me,enemy=map(totals,slices)
            row['checkpoints'][seconds]=dict(state=diagnose(me,enemy),own=me,enemy=enemy)
        audit.append(row)
    output={}
    for arm in sorted(set(r['arm'] for r in audit)):
        data=[r for r in audit if r['arm']==arm]
        bytime={}
        for sec in (900,1800,2700,3600,5400,7200):
            if sec>p['jobs'][0]['match']['seconds']:continue
            live=[r for r in data if sec in r['checkpoints']]
            bytime[sec]=dict(unresolved=len(live),
                             states=Counter(r['checkpoints'][sec]['state'] for r in live),
                             later=Counter(r['end'] for r in live))
        output[arm]=dict(games=len(data),outcomes=Counter(r['end'] for r in data),
                         opportunity_games=sum(bool(r['opportunities']) for r in data),
                         longest_quiet=max(r['max_both_still'] for r in data),bytime=bytime)
        print(arm,len(data),output[arm]['outcomes'],'opportunities',output[arm]['opportunity_games'],
              'fully still max s',output[arm]['longest_quiet'],[(s,dict(q['states'])) for s,q in bytime.items()])
    arena.write(ARENA/name/'activity.json',dict(summary=output,rows=audit))
    if prior:print('prefix verified',sum(r['prefix'] for r in audit),'/',len(audit))


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('name')
    p.add_argument('--prior',action='store_true')
    a=p.parse_args()
    analyze(a.name,a.prior)
