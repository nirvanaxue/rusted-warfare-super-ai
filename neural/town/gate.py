"""Freeze a single candidate, competitor list, endpoints and fresh family inventory, then run once."""
from __future__ import annotations
import argparse
from collections import defaultdict,Counter
from pathlib import Path
import statistics as st
from ..field import ARENA,RELEASE20,arena,sha,b,launch
from ..fieldstats import load_batch,tag
from .worlds import FOLDER,MANIFEST
from .score import compare

PROTOCOL=ARENA/'town_protocol.json'
NAME='town_confirmation'
BUILD='town_room4'
SEED=946812
RIVALS=['v020','v111','v110']
DEV=['town_ward','town_pilot']
FIRST=RELEASE20+'+seaWard+seaVault+seaHoldback'
OPTIONS=[FIRST+'+seaSpear+seaTutor',FIRST+'+seaTutor',FIRST]


def pick():
    evidence={}
    for name in DEV:
        p,rs=load_batch(name)
        if not all(r['verified'] and r['split'] not in ('district','test') for r in rs):
            raise ValueError('Invalid or leaked development data')
        if p['build']!=BUILD or p['rival_modes']!={'v020':RELEASE20}:raise ValueError('incompatible development')
        before={tag(r):r for r in rs if r['arm']==RELEASE20}
        if len(before)!=(24 if name=='town_ward' else 32):raise ValueError('fixtures')
        summaries={}
        for opt in OPTIONS:
            after={tag(r):r for r in rs if r['arm']==opt}
            if set(after)!=set(before):raise ValueError('not paired')
            pairs=[(after[k],v) for k,v in before.items()]
            summaries[opt]={str(t):compare(pairs,t) for t in [1800,3600]}
        evidence[name]=summaries
    def score(a):
        ds=[evidence[n][a][s]['delta'][0] for n in DEV for s in ('1800','3600')]
        # Equal weight for the familiar and original development groups, penalize worst-group regression.
        return st.mean(ds)+min(ds)*.20
    return max(OPTIONS,key=score),evidence


def freeze():
    if PROTOCOL.exists() or (ARENA/NAME).exists():raise ValueError('Already registered')
    selected,dev=pick()
    p,_=load_batch('town_pilot')
    lk=arena.read(ARENA/'sea_local_candidate.json')
    files=dict(lk['files'])
    if 'seaTutor' in selected:files['urban']='town_layout1/plot.bin'
    models={k:sha(ARENA/'weights'/v)for k,v in files.items()}
    for n in DEV:
        q,_=load_batch(n)
        if q['engine']!=p['engine'] or any(q['models'][k]!=v for k,v in models.items()):raise ValueError('weight drift')
    maps=[x for x in arena.read(MANIFEST) if x['split']=='district']
    other=[x for x in arena.read(MANIFEST) if x['split']!='district']
    if (len(maps)!=64 or len(set(x['family']for x in maps))!=32 or len(set(x['sha']for x in maps+other))!=80
            or any(x['sha']!=sha(FOLDER/x['name'])for x in maps)
            or any(x['terrain'] not in ('land','water')for x in maps)):raise ValueError('layout')
    if b.fingerprint(ARENA/'build'/BUILD/'classes')!=p['engine']:raise ValueError('Build drift')
    data=dict(candidate=selected,control=RELEASE20,opponents=RIVALS,build=BUILD,engine=p['engine'],files=files,models=models,
              layouts=sha(MANIFEST),seed=SEED,script=sha(Path(__file__)),metrics=sha(Path(__file__).with_name('score.py')),
              runner=sha(Path(__file__).parents[1]/'field.py'),dev=dev,
              inputs={n:sha(ARENA/n/'report.json')for n in DEV},matches=768,
              primary=1800,limit=3600,clock=900,bootstrap=10000,average=.55,lower=.5,paired_lower=-.05,open_delta=.03,
              scope='Unseen generator families; no claim of superiority to humans. Improvements in behavior and strength reported separately.')
    arena.write(PROTOCOL,data)
    print('Frozen',selected,sha(PROTOCOL),flush=True)


def collect(resume,workers):
    q=arena.read(PROTOCOL)
    if sha(MANIFEST)!=q['layouts'] or sha(Path(__file__))!=q['script']:raise ValueError('Registration changed')
    models=[k+'='+str(ARENA/'weights'/v) for k,v in q['files'].items()]
    opts=argparse.Namespace(name=NAME,build=BUILD,maps='district',base='v111',against=','.join(RIVALS),arms=RELEASE20+','+q['candidate'],
              seeds=str(SEED),seconds=3600,clock=900,workers=workers,income=2.5,model=models,league=False,seats='1',resume=resume)
    launch(opts)


def evaluate():
    q=arena.read(PROTOCOL)
    p,rs=load_batch(NAME)
    if (q['script']!=sha(Path(__file__)) or p['runner']!=q['runner'] or q['metrics']!=sha(Path(__file__).with_name('score.py'))
        or len(rs)!=q['matches'] or p['models']!=q['models'] or p['engine']!=q['engine'] or p['clock']!=900
        or q['layouts']!=sha(MANIFEST) or p['maps']!=arena.read(MANIFEST) or p['rival_modes']!={'v020':RELEASE20}
        or any(sha(ARENA/k/'report.json')!=h for k,h in q['inputs'].items())):raise ValueError('Protocol mismatch')
    layouts={x['id']:x for x in p['maps'] if x['split']=='district'}
    if any(x['sha']!=sha(FOLDER/x['name'])for x in layouts.values()):raise ValueError('layout drift')
    index=defaultdict(dict);bad=set()
    for r in rs:
        x=layouts[r['map']]
        j=p['jobs'][r['index']]['match']
        if (r['opp'] not in RIVALS or r['side'] not in [0,1] or r['team']!=[0,r['seat']][r['side']]
            or r['arm'] not in (RELEASE20,q['candidate']) or j['seconds']!=3600 or j['income']!=2.5
            or j['map']!='maps/skirmish/'+x['name'] or r['seed']!=SEED+x['id']
            or any(x[k]!=r[k] for k in ('family','seat','split','style'))):raise ValueError('wrong fixture')
        if not r['verified']:bad.add(r['family'])
        if r['arm'] in index[tag(r)]:raise ValueError('duplicate game')
        index[tag(r)][r['arm']]=r
    if len(index)!=384 or any(len(v)!=2 for v in index.values()):raise ValueError('incomplete')
    pairs=[(v[q['candidate']],v[RELEASE20])for k,v in index.items() if v[RELEASE20]['family'] not in bad]
    if any(p['jobs'][a['index']]['match']!=p['jobs'][z['index']]['match'] for a,z in pairs):raise ValueError('room mismatch')
    report=dict(registration=sha(PROTOCOL),report=sha(ARENA/NAME/'report.json'),excluded=sorted(bad),scores={})
    for t in (1800,3600):
        row={}
        for rival in RIVALS+['all']:
            for group in ['all','land','water']:
                sub=[(a,z)for a,z in pairs if rival in ('all',a['opp']) and group in ('all',layouts[a['map']]['terrain'])]
                val=compare(sub,t,10000)
                row[rival+'_'+group]=val
                if group=='all' or rival=='all':print(t,rival,group,val['new'],val['base'],val['direct'],val['delta'],flush=True)
        report['scores'][t]=row
    primary=report['scores'][1800]
    report['absolute']=not bad and all(primary[k+'_all']['direct'][0]>=.55 and primary[k+'_all']['direct'][1]>.5
                                        for k in RIVALS)
    report['relative']=not bad and all(item['delta'][1]>=-.05 and item['unresolved_delta']<=.03 for item in primary.values())
    report['passed']=report['absolute'] and report['relative']
    arena.write(ARENA/NAME/'gate.json',report)
    print('Strength screen',report['passed'])


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('step',choices=['freeze','start','resume','evaluate','pipeline'])
    parser.add_argument('--workers',type=int,default=8)
    x=parser.parse_args()
    if x.step in ('freeze','pipeline'):freeze()
    if x.step in ('start','resume','pipeline'):collect(x.step=='resume',x.workers)
    if x.step!='freeze':evaluate()
