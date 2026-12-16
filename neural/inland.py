"""Follow-up only. Preserves the failed sealed comparison and tracks a fresh set of land maps separately."""
import argparse
from unittest.mock import patch
from pathlib import Path
from . import field
from .fieldstats import ARENA,load_batch,sha,tag,arena
from .sea_gate import LOCK,group
from .tidework import worlds

META=ARENA/'sea_inland_maps.json'
FIX=ARENA/'sea_inland_plan.json'
NAME='sea_landcheck'
BUILD='sea_inland'
SEED=712451


def launch(resume):
    lock=arena.read(LOCK)
    original=lock['arm']
    new=original+'+seaStable'
    if not resume:
        if FIX.exists() or META.exists():raise ValueError('already registered')
        layouts=[worlds.generate(i+j,v,inland=True) for i in (0,10,20) for j in range(6,10) for v in (0,1)]
        old={m['sha'] for m in arena.read(worlds.MANIFEST)}
        if len({d['sha'] for d in layouts}-old)!=24:raise ValueError('Overlap')
        arena.write(META,layouts)
        if not (ARENA/'build'/BUILD/'build.json').exists():field.build(BUILD)
        stamp=arena.read(ARENA/'build'/BUILD/'build.json')
        arena.write(FIX,dict(source=sha(LOCK),layouts=sha(META),engine=stamp['engine'],models=lock['models'],
                             seed=SEED,original=original,new=new,script=sha(Path(__file__)),
                             purpose='Follow-up land regression check; same generators, different seeds. No promotion.',
                             n=288,order=['net0',original,new],observation=[1800,3600]))
    protocol=arena.read(FIX)
    if protocol['layouts']!=sha(META) or protocol['script']!=sha(Path(__file__)):raise ValueError('protocol')
    models=[k+'='+str(ARENA/'weights'/v) for k,v in lock['files'].items()]
    args=argparse.Namespace(maps='blind_land',name=NAME,base='v111',against='v111,v110',
          arms=','.join(protocol['order']),seeds=str(SEED),build=BUILD,clock=900,seconds=3600,
          workers=6,income=2.5,model=models,resume=resume,league=False,seats='1')
    with patch.object(worlds,'MANIFEST',META):field.launch(args)


def evaluate():
    registered=arena.read(FIX)
    p,rs=load_batch(NAME)
    if (len(rs)!=288 or p['models']!=registered['models'] or p['engine']!=registered['engine']
          or p['maps']!=arena.read(META) or sha(META)!=registered['layouts'] or registered['script']!=sha(Path(__file__))
          or any(not r['verified'] or r['seed']!=SEED+r['map'] for r in rs)):raise ValueError('follow-up')
    for x in p['maps']:
        if sha(worlds.FOLDER/x['name'])!=x['sha']:raise ValueError('layout drift')
    groups=[{tag(r):r for r in rs if r['arm']==k} for k in registered['order']]
    if any(len(d)!=96 or d.keys()!=groups[0].keys() for d in groups):raise ValueError('missing fixture')
    if any(any(p['jobs'][d[k]['index']]['match']!=p['jobs'][base['index']]['match'] for d in groups)
           for k,base in groups[0].items()):raise ValueError('match difference')
    summary={}
    for t in (1800,3600):
        for opp in ('v111','v110','all'):
            for i,j,k in [(1,0,'previous'),(2,0,'fixed'),(2,1,'difference')]:
                subset=[(groups[i][key],groups[j][key]) for key,z in groups[0].items() if opp=='all' or z['opp']==opp]
                data=group(subset,t)
                summary[f'{t}_{opp}_{k}']=data
                print(t,opp,k,data['candidate'],data['reference'],data['changed'],flush=True)
    arena.write(ARENA/NAME/'followup.json',dict(protocol=sha(FIX),report=sha(ARENA/NAME/'report.json'),summary=summary))


if __name__=='__main__':
    a=argparse.ArgumentParser()
    a.add_argument('action',choices=['launch','resume','evaluate'])
    s=a.parse_args().action
    if s!='evaluate':launch(s=='resume')
    evaluate()
