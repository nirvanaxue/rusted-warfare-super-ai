"""Isolated native turret drill. Both seats use normal commands and map fog."""
from . import schedule
from .schedule import ARENA,arena
from unittest.mock import patch
from ..town import course
import sys

def arrange(jobs,args):
    folder=ARENA/'arc_cases'
    folder.mkdir(exist_ok=True)
    out=[]
    for stage,(tier,dx,dy) in enumerate([(1,222,0),(1,201,0),(1,190,92),(1,158,-160),(2,222,0),(2,201,0)],start=601):
        name='stage'+str(stage)
        file=folder/(name+'-clock.txt')
        rows=[(1,'commandCenter',550,490),(0,'commandCenter',2990,3070),(1,'builder',490,430),(0,'builder',3040,3070),
              (0,'c_turret_t%d_lightning'%tier,990,490),(1,'mechMinigun',990-dx,490+dy)]
        stage=600+(stage-601)*15
        data=f'{stage*60} 0 0\n'+''.join(f'{s} {v} {x} {y} 1 1 1 0 1\n' for s,v,x,y in rows)
        if not file.exists():file.write_text(data,'utf8',newline='\n')
        assert file.read_text('utf8')==data
        args.model.append(name+'='+str(file))
        for r in jobs:
            if r['side']==1:
                out.append(dict(r,stage=stage,input=name,split='recreated',match=dict(r['match'],seed=190417,
                         role_fixture='recorded-stage'),initial=[0,0],entities=len(rows)))
    return out

if __name__=='__main__':
    version=sys.argv[1]
    arm=arena.read(ARENA/'x_rematch_challenge.json')['recipe']
    with patch.object(course,'arrange',arrange):
        schedule.run('clock'+version,version,arm+','+arm+'+ArcStep','1','v021',125,6,course='big',points=(600,),weight='clash3')
