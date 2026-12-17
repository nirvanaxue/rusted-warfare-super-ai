"""Separate validation, scenario reconstructions and setup failures in this round."""
import argparse
from collections import Counter
from ..sea_audit import audit
from ..fieldstats import arena,ARENA,sha,load_batch
from .score import run

EXCLUDE={'town_warmsea':'unverified snapshot','town_warmland':'unverified snapshot',
         'town_normsea':'roster changed on load','town_normland':'roster changed on load'}
CHECKS={'town_room1sea','town_room1land'}


def check(complete=False):
    accepted=[]
    private=[]
    total=Counter()
    excluded=[]
    for root in sorted(ARENA.glob('town_*')):
        if root.name.startswith('town_x_'):continue  # 0.2.2 is covered by advance.audit
        if not (root/'plan.json').is_file():continue
        key=root.name
        if key in EXCLUDE:
            n=len(arena.read(root/'plan.json')['jobs'])
            excluded.append(dict(name=key,trials=n,reason=EXCLUDE[key]))
            continue
        if not (root/'report.json').is_file():
            if complete:raise ValueError('Pending fixtures '+key)
            continue
        path=root/'trace_audit.json'
        if not path.exists():audit(key)
        v=arena.read(path)
        if v['plan']!=sha(root/'plan.json') or v['report']!=sha(root/'report.json'):
            raise ValueError('Changed phase')
        if key.startswith('town_room') and key not in CHECKS:raise ValueError('Check purpose')
        p,r=load_batch(key)
        if (root/'metrics.json').is_file():
            if arena.read(root/'metrics.json')['source']!=v['report']:raise ValueError('Metrics drift')
        elif key!='town_baseline' and key not in CHECKS and key!='town_confirmation':
            run(key)
        category='full'
        if key in CHECKS:category='short'
        elif r[0]['split']=='recreated':
            category='recreated' if p.get('stage_clock')=='absolute_tick_plus_continuation' else 'timing_probe'
        total[category]+=v['matches']
        total['invalid']+=len(v['invalid'])
        total['commands']+=v['commands']
        total['game_seconds']+=v['game_seconds']
        accepted.append(dict(name=key,kind=category,games=v['matches'],invalid=len(v['invalid']),
                             engine=v['engine'],report=v['report'],peak=v['peak']))
    print(dict(total),len(accepted),'setup exclusions',sum(s['trials']for s in excluded))
    if complete:arena.write(ARENA/'town_check.json',dict(counts=total,sets=accepted,excluded=excluded))


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--complete',action='store_true')
    check(p.parse_args().complete)
