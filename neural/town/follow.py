"""New development follow-up after the first frozen comparison. Do not overwrite its verdict."""
import argparse
from collections import defaultdict
from unittest.mock import patch
from ..field import ARENA,arena,sha,b,RELEASE20,build,launch
from . import worlds
from .gate import PROTOCOL
from .score import compare
from ..fieldstats import load_batch,tag
from pathlib import Path

NAME='town_follow'
BUILD='town_room5'
DOC=ARENA/'town_follow.json'
LAYOUTS=ARENA/'town_second_maps.json'


def register():
    if DOC.exists() or (ARENA/NAME).exists():raise ValueError('locked')
    x=arena.read(PROTOCOL)
    layouts=[worlds.build(k,v,fresh=True) for k in range(16)for v in (0,1)]
    if len(set(m['sha']for m in layouts+arena.read(worlds.MANIFEST)))!=112:raise ValueError('Overlap')
    arena.write(LAYOUTS,layouts)
    if not (ARENA/'build'/BUILD).exists():build(BUILD)
    meta=arena.read(ARENA/'build'/BUILD/'build.json')
    plan=dict(earlier=sha(PROTOCOL),engine=meta['engine'],build=BUILD,previous=x['candidate'],
        revised=x['candidate']+'+seaStaged',baseline=RELEASE20,seed=296184,models=x['models'],files=x['files'],
        layouts=sha(LAYOUTS),matches=384,script=sha(Path(__file__)),control='two observed opponents, same seed and seat',
        purpose='exploratory follow-up, main result is unchanged')
    arena.write(DOC,plan)
    print(sha(DOC),plan['revised'],flush=True)


def run(resume):
    x=arena.read(DOC)
    opts=argparse.Namespace(name=NAME,build=BUILD,maps='district',base='v111',against='v020,v111',
        arms=','.join([RELEASE20,x['previous'],x['revised']]),seeds=str(x['seed']),seconds=3600,clock=900,workers=9,
        income=2.5,model=[k+'='+str(ARENA/'weights'/v) for k,v in x['files'].items()],
        league=False,seats='1',credits=4000,resume=resume)
    with patch.object(worlds,'MANIFEST',LAYOUTS):launch(opts)


def stats():
    x=arena.read(DOC)
    p,rs=load_batch(NAME)
    if (x['engine']!=p['engine'] or x['models']!=p['models'] or x['script']!=sha(Path(__file__)) or
          sha(LAYOUTS)!=x['layouts'] or p['maps']!=arena.read(LAYOUTS) or len(rs)!=x['matches']):raise ValueError('drift')
    maps={m['id']:m for m in p['maps']}
    groups=[{tag(q):q for q in rs if q['arm']==x[key]} for key in ('baseline','previous','revised')]
    if any(not r['verified'] or r['seed']!=x['seed']+r['map'] for r in rs):raise ValueError('quality')
    if any(len(s)!=128 or s.keys()!=groups[0].keys() for s in groups):raise ValueError('pairs')
    if any(len({str(p['jobs'][s[k]['index']]['match']) for s in groups})!=1 for k in groups[0]):raise ValueError('room')
    for m in maps.values():
        if sha(worlds.FOLDER/m['name'])!=m['sha']:raise ValueError('map')
    z={}
    for t in (1800,3600):
        for label in ('all','water','land','v111','v020'):
            for i,j,name in ((1,0,'old'),(2,0,'new'),(2,1,'difference')):
                pairs=[(a,groups[j][k]) for k,a in groups[i].items() if label in ['all',a['opp'],maps[a['map']]['terrain']]]
                r=compare(pairs,t,10000)
                z[f'{t}_{label}_{name}']=r
                if label=='all' or name=='new':print(t,label,name,r['new'],r['base'],r['delta'],flush=True)
    arena.write(ARENA/NAME/'follow.json',dict(plan=sha(DOC),source=sha(ARENA/NAME/'report.json'),metrics=z))


if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('action',choices=['start','resume','evaluate'])
    a=p.parse_args()
    if a.action=='start':register()
    if a.action!='evaluate':run(a.action=='resume')
    stats()
