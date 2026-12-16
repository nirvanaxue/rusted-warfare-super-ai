"""Prospective selection and anti-leakage checks on developer fixtures only."""
from .fieldstats import ARENA,arena,load_batch,log,tag,SCORE,sha,frames,orders
from collections import Counter
import argparse
import re
from .causal import prefix
from .activity import pulses,diagnose,totals
from .field_gate import at
from .recheck import accepted
from pathlib import Path


def match_prefix(name,refname,arm,until):
    p,a=load_batch(name)
    prior={tag(q):q for q in load_batch(refname)[1] if q['verified'] and q['arm']==arm}
    checked=[]
    for r in a:
        if not r['verified'] or tag(r) not in prior:continue
        z=prior[tag(r)]
        first=arena.job(ARENA/name,r['index'])
        base=arena.job(ARENA/refname,z['index'])
        d=prefix(first/'replays/match.replay',until)
        same=d==prefix(base/'replays/match.replay',until)
        obs=[x for x in frames(log(name,r)) if x[0]<until]
        old=[x for x in frames(log(refname,z)) if x[0]<until]
        if obs!=old or not same:raise ValueError((name,r['index'],'before fork'))
        checked.append(dict(index=r['index'],identical=True,prefix=d[1],commands=d[0]))
    print('Prefixes',name,len(checked),'/',len(a),flush=True)
    arena.write(ARENA/name/'common_start.json',checked)


def audit_late(names):
    result=[]
    first={}
    for name in names:
        p,rows=load_batch(name)
        for r in rows:
            if not r['verified']:raise ValueError((name,r['index']))
            s=log(name,r)
            path=arena.job(ARENA/name,r['index'])/'replays/match.replay'
            observations=pulses(s)
            displayed=r['team']
            mine=observations[displayed]
            opponent=observations[1-displayed]
            waves=re.findall(r'^SEA_WAVE (\d+) (\d+) (\d+) (\d+)',s,re.M)
            finishes=re.findall(r'^SEA_WAVE_END (\d+) (\w+) (true|false) (\d+) (\d+)',s,re.M)
            facilities=re.findall(r'^SEA_INDUSTRY (\d+) (\d+) (\d+) (\d+) (\d+)',s,re.M)
            eco=[i for i in orders(s) if i[4] in ('fabricatorT1','fabricatorT2','fabricatorT3')]
            token=(r['map'],r['side'],r['opp'],r['seed'],r['command_sha'])
            same_as=first.get(token)
            first[token]=[name,r['index']]
            if r['map']==27 and r['opp']=='v111':
                base=arena.job(ARENA/'overtime',r['side'])/'replays/match.replay'
            else:
                base=next((arena.job(ARENA/name,b['index'])/'replays/match.replay' for b in rows
                           if tag(b)==tag(r) and b['arm']=='net0'),None)
            check=None
            if base and 'seaPier' not in r['arm']:
                check=prefix(base,36000)==prefix(path,36000)
                if not check:raise ValueError(('unintended early change',name,r['index']))
            data=dict(source=name,index=r['index'],map=r['map'],side=r['side'],opponent=r['opp'],
                      arm=r['arm'],outcome=r['outcome'],time=r['ticks']/60,ten_min_same=check,
                      duplicate=same_as,orders=r['commands'],tail=diagnose(totals(mine[-24:]),totals(opponent[-24:])),
                      peak_fabs=max([int(e[3]) for e in facilities] or [0]),cash=mine[-1]['cash'],
                      applies=s.count('SEA_REINVEST '),first_fab=min([t for t,*_ in eco] or [0])/60,
                      waves=len(waves),finished=len(finishes),arrived=sum(t[2]=='true' for t in finishes),
                      damage=sum(int(t[3]) for t in finishes),loss=sum(t[1]=='loss' for t in finishes),
                      trajectory=[dict(t=t,cash=x['cash'],army=x['army'],mines=x['mines'],air=x['air'],opponent_army=y['army'],
                                    opposing_mines=y['mines']) for t,x,y in ((x['tick']//60,x,y) for x,y in zip(mine,opponent))
                                   if t%300==0])
            print(name,r['map'],r['side'],r['opp'],r['arm'],r['outcome'],round(data['time']),data['tail'],data['waves'],same_as,flush=True)
            result.append(data)
    arena.write(ARENA/'sea_endgame.json',result)


def cohort(name,candidate):
    p,rows=load_batch(name)
    sample=[r for r in rows if r['verified'] and r['arm']==candidate]
    return {tag(r):r for r in sample}


def training_proof():
    report={}
    for n in (1,2):
        name='sea_epoch'+str(n)
        actor=ARENA/'weights'/('sea_actor'+str(n))
        m=arena.read(actor/'metrics.json')
        p,rs=load_batch(name)
        if p['models']['ppoT'+str(n)]!=p['models']['nethistory'] or p['models']['ppoT'+str(n)]!=sha(
            ARENA/'weights'/('projects0' if n==1 else 'sea_actor1')/'actor.bin'):
            raise ValueError('not same snapshot')
        if (m['input_sha']!=sha(ARENA/name/'report.json') or m['engine']!=p['engine']
                or m['weights']!=sha(actor/'actor.bin') or m['training']['choices']<4096):
            raise ValueError('invalid update')
        if any(r['split']!='train' for r in rs):raise ValueError('map leak')
        mix=Counter(r['opp'] for r in rs)
        assert mix==dict(history=12,early=8,v111=4,v110=4,classic=2,guard=2,fort=4,rush=4)
        report[name]=dict(mix=mix,training=m['training'],weights=m['weights'],input=m['input_sha'],
                          parity=m['parity'],last=m['epochs'][-1],
                          matrix={k:Counter(r['outcome']for r in rs if r['verified'] and r['opp']==k) for k in mix})
    arena.write(ARENA/'sea_training.json',report)
    return report


if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('action',choices=['prefix','end','ppo'])
    a.add_argument('sets',nargs='*')
    args=a.parse_args()
    if args.action=='prefix':
        match_prefix('sea_experts','sea_basins','net0',950)
        match_prefix('sea_homevariants','sea_home','net0',950)
    if args.action=='end':audit_late(args.sets)
    if args.action=='ppo':training_proof()
