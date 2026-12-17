"""Fixed rooms for counterfactual training and a fresh, paired 0.2.3 comparison."""
from __future__ import annotations
from pathlib import Path
from collections import Counter
import argparse
from ..advance import worlds,schedule
from ..field import ARENA as A,arena,b,sha
from ..fieldstats import load_batch,tag

ROOT=A.parent/'branch'
BASE=arena.read(A/'x_rematch_challenge.json')['recipe']+'+ArcStep'
ENGINE="7a0688f74ba1dff74c5115115df07914f56d189513baaa89026225d14c3521f0"
METRICS=('land','water','all')
def put(path,value):
    path.parent.mkdir(parents=True,exist_ok=True)
    if not path.exists():arena.write(path,value)
    if arena.read(path)!=value:raise ValueError(f'Changed registration: {path}')
def register():
    known=set()
    for p in A.glob('*.json'):
        if p.stat().st_size>5000000 or p.name.startswith('x_branch_'):continue
        if p.name=='x_first_land.json':
            # Same immutable development subset, reused for the land ablations only.
            original=arena.read(A/'x_branch_dev.json')
            assert arena.read(p)==[r for r in original if r['terrain']=='land']
            continue
        doc=arena.read(p)
        if isinstance(doc,list):
            known.update(q['sha']for q in doc if isinstance(q,dict) and 'sha' in q)
    for name,start,table in [
        ('branch_confirm',34700,('open','ridge','fortress','shoals','canyon','causeways','winding','harbor','honeycomb','inland_sea','spiral','gulch')),
        ('branch_field',25400,('ridge','open','inland_sea','honeycomb','winding','harbor','fortress','spiral',
                                  'shoals','gulch','bays','causeways','twin_mesas','canyon','open','ridge')),
        ('branch_extra',26900,('open','shoals','canyon','inland_sea','honeycomb','gulch','fortress','harbor','ridge','causeways')),
        ('branch_dev',28400,('gulch','honeycomb','open','ridge','harbor','canyon','fortress','shoals','causeways','inland_sea'))]:
        worlds.NAMES[name]=(start,table)
        rows=[worlds.generate(name,k,v) for k in range(len(table)) for v in (0,1)]
        new={r['sha']for r in rows}
        if len(new-known)!=len(rows):raise ValueError('duplicate or reused terrain')
        known.update(new)
        m=A/('x_'+name+'.json')
        put(m,rows)
        q=dict(layout=name,manifest=sha(m),count=len(rows),seed=331744+start,baseline=BASE,engine=ENGINE,
               maps_by_type=Counter(r['terrain']for r in rows),opponents='v021,v111' if name in ('branch_field','branch_confirm') else 'v021',
               time=3600 if name!='branch_dev' else 2400,income=2.5,
               primary='score at 1800 and 3600 s, undecided 0.5. 10000 bootstrap draws by family',
               gate='positive lower 95% bound at both endpoints and non-negative 60 minute mean in each domain',
               development=name=='branch_dev')
        put(ROOT/(name+'.json'),q)
        print(name,q['maps_by_type'],sha(m))
def run(name,version,extra,part,workers,moves=None):
    q=arena.read(ROOT/('branch_'+part+'.json'))
    m=A/('x_'+q['layout']+'.json')
    assert q['manifest']==sha(m)
    recipe=BASE+('+'+extra if extra else '')
    if not extra and version=='24':assert b.fingerprint(A/'build'/'town_roomX24'/'classes')==ENGINE
    if part!='dev' and extra:
        folder=A/'build'/('town_roomX'+version)
        engine=b.fingerprint(folder/'classes')
        assert engine==arena.read(folder/'build.json')['engine']
        put(ROOT/(name+'.lock.json'),dict(compare=q,policy=recipe,engine=engine,version=version,
                net=moves,weights=sha(A/'weights'/moves/'moves.bin')if moves else None))
    schedule.run(name,version,recipe,'district',q['opponents'],q['time'],workers,
                 seed=q['seed'],income=q['income'],manifest=m,weight='clash3',moves=moves)
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name');p.add_argument('part',nargs='?',default='field')
    p.add_argument('--version',default='24');p.add_argument('--extra',default='');p.add_argument('--workers',type=int,default=6)
    p.add_argument('--moves')
    a=p.parse_args()
    if a.name=='register':register()
    else: run(**vars(a))
