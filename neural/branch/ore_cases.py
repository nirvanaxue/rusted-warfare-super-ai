"""A controlled investment window on Big Island. Only unit setup comes from the fixture."""
from .series import A,ROOT,arena,schedule
from ..town import course
from unittest.mock import patch
def arrange(jobs,args):
    folder=ROOT/'mine-drill';folder.mkdir(exist_ok=True)
    cases=[]
    for k,(grade,bank) in enumerate(((1,3900),(2,6400),(1,12000),(2,16000))):
        start=840+k*15
        rows=[(1,'commandCenter',550,490),(0,'commandCenter',2990,3070),(1,'builder',490,430),(0,'builder',3070,3150),
              (1,'extractorT'+str(grade),410,790),(1,'extractorT2',330,1250),(1,'fabricatorT1',470,570),
              (1,'mechMinigun',635,515),(1,'mechLaser',695,555),(1,'heavyTank',720,610),(1,'heavyTank',730,545)]
        data=f'{start*60} 4000 {bank}\n'+''.join(f'{s} {v} {x} {y} 1 1 1 0 1\n' for s,v,x,y in rows)
        file=folder/f'{start}.txt'
        if not file.exists():file.write_text(data,'utf8')
        assert file.read_text('utf8')==data
        name=f'stage{start}'
        args.model.append(name+'='+str(file))
        for j in jobs:
            if j['side']==1:
                cases.append(dict(j,stage=start,input=name,split='recreated',match=dict(j['match'],seed=52713,
                    role_fixture='recorded-stage'),initial=[4000,bank],entities=len(rows)))
    return cases
if __name__=='__main__':
    old=arena.read(ROOT/'confirmNext.lock.json')['policy']
    with patch.object(course,'arrange',arrange):
        schedule.run('oreCheck','B8',old+','+old+'+OreFirst','1','v021',150,4,course='big',points=(840,),
                     weight='clash3',moves='branchCombined')
