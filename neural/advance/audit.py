"""Verify native replays, plans, policy fingerprints and development exclusions independently of selection."""
from __future__ import annotations
from collections import Counter
from pathlib import Path
import argparse
from ..field import ARENA,arena,b,sha,RELEASE21
from ..sea_audit import audit
from ..fieldstats import load_batch
from .schedule import SWITCHES

def audit_all(complete=False):
    sets=[];total=Counter();missing=[]
    for root in sorted(ARENA.glob('town_x_*')):
        if not(root/'plan.json').exists():continue
        if not(root/'report.json').exists():
            missing.append(root.name);continue
        proof=root/'trace_audit.json'
        log=arena.read(proof) if proof.exists() else audit(root.name)
        if log['report']!=sha(root/'report.json') or log['plan']!=sha(root/'plan.json') or log['invalid']:
            raise ValueError(root.name)
        p,rs=load_batch(root.name)
        bad=[arm for arm in set(q['arm']for q in rs)
             if not arm.startswith(RELEASE21) or set(arm.removeprefix(RELEASE21).split('+sea')[1:])-SWITCHES]
        category='regular'
        if bad:
            if root.name!='town_x_practice' or not all('undefined' in a for a in bad):raise ValueError('unknown variant')
            category='excluded_setup'
        elif rs[0]['split']=='recreated':
            if p['stage_clock']!='absolute_tick_plus_continuation':raise ValueError('scenario clock')
            category='recreated'
        if p['engine']!=log['engine'] or log['matches']!=len(rs):raise ValueError('count')
        n=log['matches']
        total[category]+=n
        total['all_verified']+=n
        if category!='excluded_setup':
            total['commands']+=log['commands']
            total['seconds']+=log['game_seconds']
        sets.append(dict(name=root.name,kind=category,games=n,peak=log['peak'],report=log['report'],stamp=sha(proof),
             engine=p['engine'],scores={k:Counter(v['outcome']for v in rs if v['arm']==k) for k in sorted(set(q['arm']for q in rs))}))
    print('Completed',len(sets),total,'in progress',missing,flush=True)
    if complete and missing:raise ValueError('in progress')
    if complete:arena.write(ARENA/'x_inventory.json',dict(sets=sets,counts=total))
    return sets,total

if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('--complete',action='store_true')
    audit_all(a.parse_args().complete)
