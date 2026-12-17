"""Fixed opponents, common seeds, swapped seats. The replay teacher is restricted to private scenarios."""
from __future__ import annotations
from ..field import arena,b,ARENA,RELEASE21,launch,sha,build
from ..fieldstats import load_batch
from ..town.human import LOCAL
from unittest.mock import patch
import argparse
from pathlib import Path

SOURCE=ARENA/'town_follow.json'
SWITCHES=frozenset(('Relay Front Margin Tracks Estate Column Combined Funds Judge CheckFire Group Observe Pursuit '
    'Wing Mix Pool Compound Arc Massive Edge Screen Follow Depth Anchor Shelter Flak Beam Sound Risk Tempo Invest Selective Flex DepthCharge Resolve '
    'Bearing Picket Battery Rally Scramble Foundry Skirmish Endgame Focus ArcStep Flank Cadence Flight '
    'Line FoundryWindow Formation Maneuver Measured Frontline Chase Clear Pinch Commit Finish Phase DepthLine Cycle Seam Convoy Teamplay Punch Volley Steady OreFirst '
    'Channel Coast').split())
def key(s):
    if s=='base':return RELEASE21
    if s=='v020':return arena.read(SOURCE)['baseline']
    if set(s.split('+'))-SWITCHES:raise ValueError('unknown policy component '+s)
    if len(set(s.split('+')))!=len(s.split('+')):raise ValueError('repeated component '+s)
    return RELEASE21+''.join('+sea'+t for t in s.split('+'))

def run(name,version,arms,maps,enemies,seconds,workers,seed='36018',seats='1',credits=4000,income=2.5,
        course=None,points=(),manifest=None,weight=None,plus=False,moves=None):
    meta=arena.read(SOURCE)
    assert meta['revised']==RELEASE21
    models=[]
    for k,v in meta['files'].items():
        path=ARENA/'weights'/v
        if sha(path)!=meta['models'][k]:raise ValueError(k)
        models.append(k+'='+str(path))
    if course:models.append('lesson='+str(LOCAL/course/'lesson.dat'))
    if not weight and set(arms.replace(',','+').split('+')) & {'Judge','Pursuit','Observe'}:
        raise ValueError('missing contact model')
    if weight:models.append('clash='+str(ARENA/'weights'/weight/'clash.bin'))
    learned=bool(set(arms.replace(',','+').split('+')) & {'Maneuver','Measured','Frontline','Teamplay'})
    if learned and not moves:raise ValueError('missing move model')
    if moves:
        directory=ARENA/'weights'/moves
        if sha(directory/'moves.bin')!=arena.read(directory/'fit.json')['sha']:raise ValueError('move weights changed')
        models.append('moves='+str(directory/'moves.bin'))
    name='town_x_'+name
    a=argparse.Namespace(name=name,build='town_roomX'+version,maps=maps,base='plus' if plus else 'v111',against=enemies,
         arms=','.join(key(s)for s in arms.split(',')),seeds=str(seed),seconds=seconds,clock=900,workers=workers,
         income=income,model=models,league=False,seats=seats,credits=credits,course=course,points=points,
         resume=(ARENA/name/'plan.json').exists())
    if manifest:
        from ..town import worlds
        with patch.object(worlds,'MANIFEST',Path(manifest)):launch(a)
    else:launch(a)

if __name__=='__main__':
    p=argparse.ArgumentParser()
    for k in ['name','version','arms','maps','enemies']:p.add_argument(k)
    p.add_argument('seconds',type=int);p.add_argument('workers',type=int)
    for k,default in [('seed','36018'),('seats','1'),('weight',None),('manifest',None),('course',None)]:
        p.add_argument('--'+k,default=default)
    p.add_argument('--credits',type=int,default=4000)
    p.add_argument('--income',type=float,default=2.5)
    p.add_argument('--moves')
    p.add_argument('--plus',action='store_true',help='Only the test arm receives the public 1.5x income setting.')
    p.add_argument('--points',default='')
    q=vars(p.parse_args())
    q['points']=tuple(map(int,q['points'].split(',')))if q['points'] else ()
    run(**q)
