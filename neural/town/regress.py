"""Run the frozen choice at alternate spawn positions and from measured situations. No checkpoint selection."""
from __future__ import annotations
import argparse
from .gate import PROTOCOL,BUILD
from .course import arrange
from ..field import arena,ARENA,launch,RELEASE20
from ..fieldstats import load_batch

def settings():
    plan=arena.read(PROTOCOL)
    return plan,[k+'='+str(ARENA/'weights'/v)for k,v in plan['files'].items()]


def check(name,maps,opponents,seed,seconds,workers,seats='1',credits=4000,course=None,stages=(),income=2.5,staged=False):
    plan,models=settings()
    key='town_final_'+name
    if staged:
        rev=arena.read(ARENA/'town_follow.json')
        if rev['previous']!=plan['candidate'] or rev['models']!=plan['models']:raise ValueError('changed candidate')
        plan=dict(rev,candidate=rev['revised'])
        key='town_staged_'+name
    if (ARENA/key/'report.json').exists():
        p,_=load_batch(key)
        if p['engine']!=plan['engine'] or not any(r['arm']==plan['candidate'] for r in p['jobs']):
            raise ValueError('Verify prior campaign first')
        print('already complete',key,flush=True)
        return
    if course:models.append('lesson='+str(ARENA.parent/'private_town'/course/'lesson.dat'))
    q=argparse.Namespace(name=key,build=plan['build'] if staged else BUILD,maps=maps,base='v111',against=opponents,
        arms=RELEASE20+','+plan['candidate'],seeds=str(seed),seconds=seconds,clock=900,workers=workers,
        income=income,model=models,league=False,seats=seats,credits=credits,course=course,points=stages,
        resume=(ARENA/key/'plan.json').exists())
    launch(q)


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('group')
    a=p.parse_args()
    if a.group=='staged_shore':check('shore_clock','23','lesson',77164,3000,6,course='shore',stages=(1200,2400,3600,3960),staged=True)
    if a.group=='staged_cash':check('shore5000','23','v020',331909,5400,6,'1,2,3',credits=5000,staged=True)
    if a.group=='staged':
        check('maps','1,23','v020',36018,3600,4,staged=True)
        check('big','1','lesson',77167,1800,4,course='big',stages=(240,480,600,720,780,840),staged=True)
        check('late','27,32,43','v111',36018,7200,3,staged=True)
    if a.group=='late':check('late','27,32,43','v111',36018,7200,3)
    if a.group=='cases':
        check('shore_clock','23','lesson',77164,3000,2,course='shore',stages=(1200,2400,3600,3960))
        check('big_clock','1','lesson',77167,1800,2,course='big',stages=(240,480,600,720,780,840))
    if a.group=='extra':
        check('overtime','23','lesson',77164,7200,2,course='shore',stages=(1200,2400))
    if a.group=='seats':
        check('positions','12,20,23','v020,v111',36018,3600,3,'2,3')
        check('style','diagnostic','guard,rush,fort,classic',472648,3600,4)
    if a.group=='cash':
        check('income','diagnostic','v020',520101,3600,3,income=1)
        check('shore5000','23','v020',331909,5400,3,'1,2,3',credits=5000)
