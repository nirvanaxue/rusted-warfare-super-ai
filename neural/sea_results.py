"""Matched audit, including a single-module ablation. Never used to train or select an actor."""
from __future__ import annotations
import argparse
import statistics as st
from collections import Counter,defaultdict
from pathlib import Path
import re
from .fieldstats import ARENA,arena,load_batch,tag,sha,log
from .sea_gate import LOCK,group,bounds
from .field_gate import at
from .maritime import group as navy
from .activity import pulses
from .causal import prefix,ro

TARGET=Path(__file__).resolve().parents[1]/'reports/ct3-sea-03.json'


def fixtures(pairs,t):
    # Standard RWX maps have IDs and a family but no synthetic layout style.
    return group([(dict(r,style=r.get('style','builtin')),b) for r,b in pairs],t)


def summarize_measures(batch,rows):
    raw=arena.read(ARENA/batch/'sea.json')['rows']
    items={r['index']:r for r in raw}
    data=[items[r['index']] for r in rows]
    for a,b in zip(rows,data):
        if any(a[k]!=b[k] for k in ('map','side','arm','outcome')) or a['ticks']!=b['clock']:raise ValueError('mismatch')
    output=navy(data)
    output.update(hulls=Counter(d['first_hull'] or 'none' for d in data),
                  dock_by_180=sum(q['dock'] is not None and q['dock']<=10800 for q in data),
                  ship_by_180=sum(q['ship'] is not None and q['ship']<=10800 for q in data),
                  remote_by_360=sum(q['away'] is not None and q['away']<=21600 for q in data),
                  any_kept=sum(q['kept']>0 for q in data),
                  mine_minutes=sum(q['shore_time'] for q in data)/60,
                  unknown_after_completion=output['complete']-output['kept']-output['early_loss'])
    return output,items


def water():
    lock=arena.read(LOCK)
    aux=arena.read(ARENA/'sea_ablation_plan.json')
    final='sea_confirm'
    ablation='sea_ablation'
    p,rs=load_batch(final)
    q,off=load_batch(ablation)
    gate=arena.read(ARENA/final/'gate.json')
    if (aux['lock']!=sha(LOCK) or gate['lock']!=sha(LOCK) or gate['report']!=sha(ARENA/final/'report.json')
            or gate['arm']!=lock['arm'] or any(p[k]!=q[k] for k in ('models','engine','clock','maps','runner'))):
        raise ValueError('Non-comparable evaluation')
    if aux['pair']!=gate['arm'].replace('+seaM0','') or len(off)!=192:raise ValueError('Ablation')
    by_name={}
    items={}
    out={}
    for name,role,arm,plan,data in [
            (final,'candidate',gate['arm'],p,rs),(final,'base',lock['base'],p,rs),(ablation,'without_net',aux['pair'],q,off)]:
        rows=[r for r in data if r['split']=='blind_sea' and r['arm']==arm]
        if len(rows)!=192 or any(not r['verified'] for r in rows):raise ValueError('incomplete marine comparison')
        by_name[role]={tag(r):r for r in rows}
        if len(by_name[role])!=192 or set(by_name[role])!=set(by_name['candidate']):raise ValueError('unmatched pairs')
        for k,r in by_name[role].items():
            if plan['jobs'][r['index']]['match']!=p['jobs'][by_name['candidate'][k]['index']]['match']:raise ValueError('mismatched rooms')
        out[role],items[role]=summarize_measures(name,rows)
    comparison={}
    for role in ('base','without_net'):
        pairs=[(a,by_name[role][k]) for k,a in by_name['candidate'].items()]
        contrast={str(t):group(pairs,t) for t in (1800,3600)}
        for key in ('trips','arrived','complete','kept','worker_loss','early_loss','max_away'):
            vals=defaultdict(list)
            for a,b in pairs:
                vals[a['family']].append(items['candidate'][a['index']][key]-items[role][b['index']][key])
            contrast[key]=bounds([st.mean(v) for v in vals.values()])
        contrast['opponents']={v:group([(a,b) for a,b in pairs if a['opp']==v],1800) for v in ('v111','v110')}
        comparison[role]=contrast
    # Distinct recording streams per seat, with the opponent version excluded from the identity.
    used=[r for r in rs if r['arm']==gate['arm']]
    seen=set((r['map'],r['side'],r['command_sha']) for r in used)
    by_style={}
    for style in sorted(set(r['style'] for r in rs)):
        sel=[r for r in rs if r['style']==style]
        by_style[style]={a:Counter(at(r,1800) for r in sel if r['arm']==k)
                         for a,k in [('base',lock['base']),('candidate',gate['arm'])]}
    return dict(groups=out,paired=comparison,same_streams_between_versions=len(used)-len(seen),styles=by_style)


def branches(name,arm):
    p,rs=load_batch(name)
    base={tag(r):r for r in rs if r['arm']==arm and r['verified']}
    summary={}
    for a in dict.fromkeys(r['arm'] for r in rs if r['verified']):
        cases=[r for r in rs if r['arm']==a and r['verified']]
        if set(map(tag,cases))!=set(base):raise ValueError(name)
        counts=Counter();marked=Counter()
        dates=[]
        for r in cases:
            s=log(name,r)
            events=Counter(re.findall(r'^(SEA_STAND|SEA_REACT|SEA_SAVE|SEA_BRIDGE|SEA_DIP|F_DIVE|F_UNDER|F_SURFACE|SEA_HIRE|SEA_HELP|SEA_HELP_DONE|SEA_PICK|SEA_ALERT|SEA_EXTRA|SEA_EXPAND_CREW|SEA_WAVE|SEA_NAVAL_EFFECT) ',s,re.M))
            for what in ('worker','factory'):events['pick_'+what]=len(re.findall(r'^SEA_PICK .* '+what+'$',s,re.M))
            dates.extend(float(t)/60 for t in re.findall(r'^SEA_NAVAL_EFFECT (\d+)',s,re.M))
            events['tower_finished']=len(re.findall(r'^F_STATUS \d+ 12 \d+ \d+ finished ',s,re.M))
            counts.update(events)
            marked.update([k for k,v in events.items() if v])
        pairs=[(r,base[tag(r)]) for r in cases]
        if any(p['jobs'][a1['index']]['match']!=p['jobs'][b1['index']]['match'] for a1,b1 in pairs):
            raise ValueError('Different rooms')
        results={str(m):Counter(z['outcome'] for z in cases if z['map']==m) for m in sorted(set(z['map'] for z in cases))}
        summary[a]=dict(result=fixtures(pairs,p['jobs'][0]['match']['seconds']),by_map=results,events=counts,affected=marked,
                        first_naval_damage=st.median(dates) if dates else None,
                        median_seconds=st.median(r['ticks'] for r in cases)/60)
    return summary


def late():
    name='sea_capstone'
    control=arena.read(LOCK)['arm']
    p,rs=load_batch(name)
    ref={tag(r):r for r in rs if r['arm']==control}
    data=[]
    for r in rs:
        if not r['verified']:raise ValueError('late fixture')
        match=lambda q:arena.job(ARENA/name,q['index'])/'replays/match.replay'
        if prefix(match(r),48000)!=prefix(match(ref[tag(r)]),48000):raise ValueError('late divergence before treatment')
        raw=log(name,r)
        own=pulses(raw)[r['team']]
        prices=[int(x[1]) for x in re.findall(r'^SEA_CAP (\d+) (\d+) ',raw,re.M)]
        incidents=re.findall(r'^SEA_WAVE_END (\d+) (\w+) (\w+) (\d+)',raw,re.M)
        data.append(dict(map=r['map'],side=r['side'],arm=r['arm'],result=r['outcome'],seconds=r['ticks']/60,
                         command_equal=r['command_sha']==ref[tag(r)]['command_sha'],
                         workers=max(z['workers'] for z in own),peak_cash=max(z['cash'] for z in own),
                         final_cash=own[-1]['cash'],max_labs=max(prices,default=0),
                         surplus_minutes=sum(z['cash']>=58000 for z in own)/12,
                         extra=raw.count('SEA_EXTRA '),hires=raw.count('SEA_EXPAND_CREW '),
                         waves=raw.count('SEA_WAVE '),arrived=sum(e[2]=='true' for e in incidents)))
    return data


def rooms(arm):
    _,slow=load_batch('sea_slow')
    _,plus=load_batch('sea_plus')
    base={tag(r):r for r in slow if r['arm']==arm}
    if len(plus)!=len(base) or set(base)!=set(map(tag,plus)):raise ValueError('match')
    if any(not r['verified'] or r['arm']!=arm for r in plus):raise ValueError('invalid')
    return dict(regular=Counter(r['outcome'] for r in slow if r['arm']=='net0'),
                candidate=Counter(r['outcome'] for r in base.values()),boost=Counter(r['outcome'] for r in plus))


def pressure(arm):
    p,rs=load_batch('sea_styles')
    if any(not r['verified'] for r in rs):raise ValueError('Pressure test inputs')
    ref={tag(r):r for r in rs if r['arm']=='net0'}
    result={}
    for opp in ('guard','fort','rush','classic'):
        pairs=[(r,ref[tag(r)]) for r in rs if r['arm']==arm and r['opp']==opp]
        if len(pairs)!=16:raise ValueError('Missing opponent')
        result[opp]={str(t):fixtures(pairs,t) for t in (1800,3600)}
    return result


def first_land_difference():
    name='sea_confirm'
    _,rs=load_batch(name)
    ref={tag(r):r for r in rs if r['arm']=='net0'}
    result=[]
    for r in rs:
        b=ref[tag(r)]
        if r['split']!='blind_land' or r['outcome']==b['outcome']:continue
        def stream(q):
            return ro.inspect(arena.job(ARENA/name,q['index'])/'replays/match.replay')['commands']
        tick=next(min(x['tick'],y['tick']) for x,y in zip(stream(b),stream(r)) if x!=y)
        trace=log(name,r)
        first=re.search(r'^SEA_REINVEST (\d+) (\d+)',trace,re.M)
        if not first or tick!=int(first[1]):raise ValueError('No causal alignment')
        own=pulses(trace)[r['team']]
        state=next(x for x in reversed(own) if x['tick']<=tick)
        result.append(dict(map=r['map'],team=r['team'],opp=r['opp'],tick=tick,
                    source=r['index'],sample=state['tick'],cash=state['cash'],mines=state['mines'],
                    army=state['army'],original=b['outcome'],candidate=r['outcome']))
    return result


def candidate():
    stamp=arena.read(ARENA/'sea_inland_plan.json')
    lock=arena.read(LOCK)
    record=dict(stage='local candidate only',arm=stamp['new'],engine=stamp['engine'],build='sea_inland',
                files=lock['files'],models=stamp['models'],comparisons={},promotion=False)
    if stamp['source']!=sha(LOCK):raise ValueError('Invalid lineage')
    for key,val in record['files'].items():
        if sha(ARENA/'weights'/val)!=record['models'][key]:raise ValueError('Weights changed')
    for n,base,count in [('sea_bridge_end','sea_capstone',6),('sea_bridge_dev','sea_trials',16)]:
        p,r=load_batch(n)
        if p['models']!=stamp['models'] or p['engine']!=stamp['engine'] or len(r)!=count:
            raise ValueError('Local candidate drift')
        old,rs=load_batch(base)
        ref={tag(x):x for x in rs if x['arm']==lock['arm']}
        equal=0
        for x in r:
            prev=ref[tag(x)]
            if (x['arm']!=stamp['new'] or not x['verified'] or not prev['verified'] or
                  p['jobs'][x['index']]['match']!=old['jobs'][prev['index']]['match']):raise ValueError('Fixture drift')
            equal+=int(x['command_sha']==prev['command_sha'])
        record['comparisons'][n]=dict(source=base,exact=equal,total=count,results=Counter(q['outcome'] for q in r),
                    cases=[dict(map=q['map'],side=q['side'],outcome=q['outcome'],seconds=q['ticks']/60) for q in r])
    record['interception']=branches('sea_intercept',stamp['new'])
    return record


def assemble():
    def read(n):return arena.read(ARENA/n)
    inv=read('sea_inventory.json')
    for groupdata in inv['sets']:
        if sha(ARENA/groupdata['batch']/'report.json')!=groupdata['report']:raise ValueError('unchecked report')
    protocol=arena.read(LOCK)
    final=protocol['arm']
    traces=read('sea_confirm/orders.json')
    for d in traces.values():
        if any(int(v.get('accepted',0))!=int(v.get('native_ok',0)) for v in d.values()):raise ValueError('raw receipt')
    networks={}
    for n in ('sea_cross_m0','sea_cross_m1','sea_opening','sea_actor1','sea_actor2'):
        path=ARENA/'weights'/n
        m=arena.read(path/'metrics.json')
        record={k:v for k,v in m.items() if k in ('train','training','dev','results','out_of_family','weights','hash','epoch','seed')}
        if (path/'parity.json').exists():record['parity']=arena.read(path/'parity.json')
        networks[n]=record
    failed=[d for d in ARENA.glob('sea_*/error-*') if (d/'result.json').is_file()]
    local=candidate()
    output=dict(round='ct3-sea-03',registered=protocol,local_candidate=local,inventory=inv,models=networks,
                failed_attempts=[dict(batch=d.parent.name,case=d.name,reason=arena.read(d/'result.json')['reason']) for d in failed],
                match_decision=read('sea_confirm/gate.json'),orders=traces,water=water(),activity=read('sea_confirm/activity.json')['summary'],
                training=read('sea_training.json'),long_distance=read('sea_distance.json'),
                calibration=read('sea_calibration.json'),room=rooms(final),
                variants={n:branches(n,final) for n in ('sea_contest','sea_dispute','sea_operations','sea_capstone','sea_channel_test','sea_shore')},
                ford_dev=read('sea_channel_test/sea.json')['summary'],
                shore_dev=read('sea_shore/sea.json')['rows'],
                extra_time=late(),pressure=pressure(final),positions=read('sea_moreseats.json'),
                land_regression=first_land_difference(),land_followup=read('sea_landcheck/followup.json'),
                development=read('sea_rounds.json'),historical_endgames=[
                {k:v for k,v in d.items() if k!='trajectory'} for d in read('sea_endgame.json')])
    arena.write(ARENA/'sea_local_candidate.json',local)
    arena.write(TARGET,output)
    print(TARGET,sha(TARGET),flush=True)


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--water',action='store_true')
    a=p.parse_args()
    if a.water:arena.write(ARENA/'sea_contrast.json',water())
    else:assemble()
