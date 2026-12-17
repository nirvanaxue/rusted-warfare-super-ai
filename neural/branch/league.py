"""Edition-vs-edition, public multiplier and late-game regression tests. No user game input."""
from __future__ import annotations
from unittest.mock import patch
from . import series
from .series import BASE,ROOT,A,arena,b,sha,put,schedule,load_batch,tag
from .. import field
import argparse

def launch(name,which,recipe,version,model,workers):
    directory=A/'build'/('town_roomX'+version)
    dev=arena.read(directory/'build.json')
    if b.fingerprint(directory/'classes')!=dev['engine']:raise ValueError('changed classes')
    baseline=arena.read(ROOT/'branch_field.json')
    original=arena.read(A/'build/town_roomX24/build.json')
    assert original['engine']==baseline['engine']
    diff=[n for n,h in original['sources'].items()if dev['sources'].get(n)!=h]
    maps='4,12,3,20,1,23,22,45,2,6,15,24,11,17,35,38'
    seed=701493
    seconds=3600
    opts={}
    if which=='duel':
        opp='v023'
    elif which=='standard':
        maps='4,12,3,20,1,23,22,45'
        opp='v023,v021';seed=325801;opts['income']=1.0
    elif which=='rotated':
        maps='12,20,22,23,45,15,24,11,17,35,38,39'
        opp='v023';seed=723953;opts['seats']='2,3'
    elif which in ('plus','fair'):
        maps='4,12,20,3,1,23,22,45'
        opp='v021,hold';opts['plus']=which=='plus';seed=607773
    elif which=='long':
        maps='27,32,43';opp='v111';seed=36018;seconds=7200
    elif which=='shore':
        # Only the earlier training positions, from the original authorized source.
        # No viewer handovers and no starts at 60 minutes.
        maps='23';opp='lesson';seconds=7200
        opts.update(course='shore',points=(1200,2400,3000))
    elif which=='tank':
        maps='1';opp='lesson';seconds=1800
        opts.update(course='big',points=(480,600,720,780,840))
    elif which=='armored':
        maps='4,12,3,20,22,45';opp='press,hold';seed=602597;seconds=2400
    else:raise ValueError('unknown series')
    qual=next((arena.read(path) for path in ROOT.glob('*.lock.json')if arena.read(path).get('policy')==recipe and arena.read(path).get('version')==version),None)
    if model and (not qual or qual['weights']!=sha(A/'weights'/model/'moves.bin')):raise ValueError('unregistered network')
    put(ROOT/(name+'.league.json'),dict(name=name,which=which,version=version,policy=recipe,model=model,
        against=opp,maps=maps,seconds=seconds,seed=seed,old=BASE,changed=diff,engine=dev['engine'],points=list(opts.get('points',())),
        **({'seats':opts['seats']}if 'seats' in opts else {}),**({'income':opts['income']}if 'income' in opts else {})))
    with patch.dict(field.POLICIES,v023=field.POLICIES['v111']),patch.dict(field.TOWN_RIVALS,v023=schedule.key(BASE)):
        schedule.run(name,version,recipe,maps,opp,seconds,workers,seed=seed,weight='clash3',moves=model,**opts)
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name');p.add_argument('which');p.add_argument('workers',type=int)
    p.add_argument('--lock',default='eqNext')
    opts=p.parse_args()
    q=arena.read(ROOT/(opts.lock+'.lock.json'))
    launch(opts.name,opts.which,q['policy'],q['version'],q['net'],opts.workers)
