"""Paired comparisons to the previous mobile policy, using disjoint generated layouts."""
from __future__ import annotations
import argparse
from collections import Counter
from . import worlds, schedule
from ..field import ARENA, arena, b, sha
from ..fieldstats import load_batch, tag
from ..town.score import compare
from ..layouts import FOLDER
from .data import FIELDS
from statistics import mean

def register():
    # Rotations share family identifiers; generate with an unused terrain seed.
    table=('ridge','harbor','open','shoals','fortress','gulch','spiral','causeways','honeycomb','inland_sea','canyon','bays')
    worlds.NAMES['rematch']=(21300,table)
    rows=[worlds.generate('rematch',i,j) for i in range(len(table)) for j in (0,1)]
    prior=set()
    for f in ARENA.glob('*.json'):
        if f.name=='x_rematch.json' or f.stat().st_size>5000000:continue
        values=arena.read(f)
        if isinstance(values,list):prior.update(v['sha'] for v in values if isinstance(v,dict) and 'sha' in v)
    assert len({r['sha'] for r in rows}-prior)==len(rows)
    worlds.write('rematch',rows)
    base=arena.read(ARENA/'x_protocol_update.json')
    plan=dict(seed=876231,seconds=3600,income=2.5,opponents='v021,v111',base=base['arm'],
              expected=4*len(rows),maps=sha(ARENA/'x_rematch.json'),old_engine=base['engine'],
              measures=[1200,1800,3600],rule='lower family-bootstrap bound above zero at 1800 and 3600, neither terrain negative at 3600')
    worlds.write('rematch_rules',plan)
    print(plan['expected'],Counter(r['terrain']for r in rows))

def run(which,version,recipe,workers,weight='clash2'):
    config=arena.read(ARENA/'x_rematch_rules.json')
    path=ARENA/'x_rematch.json'
    if sha(path)!=config['maps']:raise ValueError('changed maps')
    folder=ARENA/'build'/('town_roomX'+version)
    engine=arena.read(folder/'build.json')['engine']
    if engine!=b.fingerprint(folder/'classes'):raise ValueError('different engine')
    if which=='prior':
        if engine!=config['old_engine']:raise ValueError('wrong reference')
        recipe=config['base']
    worlds.write('rematch_'+which,dict(engine=engine,recipe=recipe,model=sha(ARENA/'weights'/weight/'clash.bin'),
                 rules=sha(ARENA/'x_rematch_rules.json'),version=version))
    schedule.run('rematch_'+which,version,recipe,'district',config['opponents'],config['seconds'],workers,
                 seed=config['seed'],income=config['income'],manifest=path,weight=weight)

def assess():
    rules=arena.read(ARENA/'x_rematch_rules.json')
    maps=arena.read(ARENA/'x_rematch.json')
    if sha(ARENA/'x_rematch.json')!=rules['maps'] or any(sha(FOLDER/r['name'])!=r['sha'] for r in maps):
        raise ValueError('terrain drift')
    terrain={r['id']:r['terrain'] for r in maps}
    results={}
    for which in ('prior','challenge'):
        lock=arena.read(ARENA/('x_rematch_'+which+'.json'))
        name='town_x_rematch_'+which
        p,rows=load_batch(name)
        if (lock['rules']!=sha(ARENA/'x_rematch_rules.json') or lock['engine']!=p['engine'] or
            p['models']['clash']!=lock['model'] or p['maps']!=maps or len(rows)!=rules['expected']):
            raise ValueError('protocol mismatch')
        if which=='prior' and (lock['engine']!=rules['old_engine'] or lock['recipe']!=rules['base']):
            raise ValueError('wrong prior')
        expected=arena.read(ARENA/'town_follow.json')['models']
        if p['models']!={**expected,'clash':lock['model']}:raise ValueError('unexpected policy weights')
        keyed={}
        for r in rows:
            spec=p['jobs'][r['index']]['match']
            if not r['verified'] or r['arm']!=schedule.key(lock['recipe']) or tag(r) in keyed:
                raise ValueError('invalid game')
            if (r['seed']!=rules['seed']+r['map'] or spec['seconds']!=rules['seconds'] or
                spec['income']!=rules['income'] or spec['peace_seconds'] or 'role_fixture' in spec):
                raise ValueError('room settings')
            loc=ARENA/name/('match-%04d'%r['index'])
            if sha(loc/'engine.log')!=r['log'] or sha(loc/'replays/match.replay')!=r['replay']:raise ValueError('altered evidence')
            snap={};counts=Counter()
            with (loc/'engine.log').open(encoding='utf8',errors='replace') as log:
                for line in log:
                    if line.startswith('X_ECO '+str(r['team'])+' '):
                        _,_,tick,*rest=line.split()
                        if int(tick) in [36025,72025]:snap[int(tick)//3600]=dict(zip(FIELDS,map(int,rest),strict=True))
                    elif line.startswith('R_LINE '+str(r['team'])+' '):
                        rays,hits,helped=map(int,line.split()[3:])
                        counts.update(rays=rays,cross=hits,help=helped)
                    elif line.startswith('R_FINISH '+str(r['team'])+' '):
                        counts.update([line.split()[3]])
                    elif line.startswith('R_ARMOR '+str(r['team'])+' '):counts.update(['armor'])
            keyed[tag(r)]=dict(r,snap=snap,counts=counts,room=spec)
        results[which]=keyed
    new,old=results['challenge'],results['prior']
    if new.keys()!=old.keys() or any(new[k]['room']!=old[k]['room'] for k in new):raise ValueError('broken pair')
    summary={}
    for group in ('all','land','water',*rules['opponents'].split(',')):
        pairs=[(new[k],old[k]) for k in new if group in ('all',terrain[k[0]],k[2])]
        if not pairs:raise ValueError(group)
        comp={str(t):compare(pairs,t,10000) for t in rules['measures']}
        events=sum((u['counts'] for u,v in pairs),Counter())
        mid={}
        for mark in [10,20]:
            active=[pair for pair in pairs if all(mark in r['snap'] for r in pair)]
            mid[mark]=dict(pairs=len(active))
            if active:
                for key in ('income','strike','heavy','value','engaging','mines','cover'):
                    mid[mark][key]=[round(mean(pair[j]['snap'][mark][key] for pair in active),2) for j in (1,0)]
        summary[group]=dict(times=comp,events=events,mid=mid)
        print(group,comp['3600']['base'],comp['3600']['new'],comp['3600']['delta'])
    passed=all(summary['all']['times'][m]['delta'][1]>0 for m in ('1800','3600')) and all(
        summary[g]['times']['3600']['delta'][0]>=0 for g in ('land','water'))
    data=dict(comparison=summary,stronger=passed,protocol=rules,hashes={k:sha(ARENA/('town_x_rematch_'+k)/'report.json')for k in results})
    arena.write(ARENA/'x_rematch_results.json',data)
    print('Strength gate',passed)
    return data

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('action',choices=['register','prior','challenge','assess'])
    parser.add_argument('version',nargs='?',default='16')
    parser.add_argument('recipe',nargs='?',default='')
    parser.add_argument('--workers',type=int,default=6)
    parser.add_argument('--weight',default='clash2')
    opt=parser.parse_args()
    if opt.action=='register':register()
    elif opt.action=='assess':assess()
    else:run(opt.action,opt.version,opt.recipe,opt.workers,opt.weight)
