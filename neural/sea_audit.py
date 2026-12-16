"""Offline provenance checks and outcome audit for CT3 maritime work. Never opens a pending batch."""
from __future__ import annotations
import argparse
import gzip
import re
from collections import Counter,defaultdict
from .field import ARENA,b,arena,sha,command_hash
from .fieldstats import load_batch
from .field_gate import at


def audit(key):
    root=ARENA/key
    p,rows=load_batch(key)
    stamp=arena.read(ARENA/'build'/p['build']/'build.json')
    if (p['engine']!=stamp['engine'] or p['engine']!=b.fingerprint(ARENA/'build'/p['build']/'classes')
              or p['engine']!=arena.read(root/'plan.json')['engine']):raise ValueError('Engine changed')
    if p['models']!={k:sha(root/(k+'.bin')) for k in p['models']}:raise ValueError('Model changed')
    tally=defaultdict(Counter)
    unique=set()
    different=Counter()
    max_units=0
    invalid=[]
    total=0
    frames=0
    env_seconds=verify_seconds=game_seconds=0
    for idx,r in enumerate(sorted(rows,key=lambda r:r['index'])):
        item=p['jobs'][idx]
        j=item['match']
        d=arena.job(root,idx)
        result=arena.read(d/'result.json')
        if (r['index']!=idx or arena.read(d/'match.json')!=j or r!=arena.read(d/'audit.json')
            or r['team']!=[0,r['seat']][r['side']] or result['map']!=j['map'] or r['seed']!=j['seed']
            or result['seed']!=j['seed'] or result['status']!='valid'):
            raise ValueError(('Job changed',d))
        expected=result['outcome']
        if expected=='win' and result['winner']!=r['side']:expected='loss'
        if r['outcome']!=expected or r['ticks']!=result['ticks']:raise ValueError('Score changed')
        factors=[1.5 if v=='crimson-ii-plus' else 1.0 for v in j['policies']]
        # arena.spec omits the optional room multiplier when it is exactly one.
        income=j.get('income',1.0)
        initial=[4000]*2
        if j.get('role_fixture')=='both-5000':initial=[5000]*2
        if j.get('role_fixture')=='recorded-stage':
            initial=[int(v)for v in item['initial']]
            if item['split']!='recreated' or r['team']!=1:raise ValueError('Unexpected stage')
        if (result['start_credits']!=initial or result['seats']!=[0,item['seat']] or result['team_income_factors']!=factors
            or result['fog']!='line-of-sight' or result['income']!=income or result['peace_seconds']!=0):
            raise ValueError(('Room changed',d))
        if (r['split'].startswith('blind_') or r['split'] in ('district','town_pilot')) and (result['starting_visible_enemies']!=[0,0] or result['start_units']!=[1,1]):
            raise ValueError('Public spawn')
        if sha(d/'engine.log')!=r['log']:raise ValueError('Trace changed')
        rep=d/result['replay']
        if sha(rep)!=r['replay'] or sha(d/'check-room'/result['replay'])!=r['replay']:
            raise ValueError(('Recording changed',d))
        if not r['verified']:
            invalid.append(idx)
            continue
        if command_hash(rep)!=(r['commands'],r['command_sha']):raise ValueError(('Commands changed',d))
        with gzip.open(d/'verification.log.gz','rb') as stream: replay=stream.read()
        limits=set(re.findall(rb'Unit cap is now: (\d+)',(d/'engine.log').read_bytes()))
        if (len(limits)!=1 or re.findall(rb'Replay: Unit cap: (\d+)',replay)!=list(limits)
            or b'RWAI_REPLAY_OK' not in replay or b'end of replay block found' not in replay
            or b"checksums don't match" in replay or b'This replay might be out of sync' in replay):
            raise ValueError(('Playback',d))
        max_units=max(max_units,*result['peak_units'])
        unique.add((r['map'],r['seat'],r['seed'],r['side'],r['command_sha']))
        total+=r['commands']
        frames+=r['frames']
        env_seconds+=r['wall']
        verify_seconds+=r['verify_seconds']
        game_seconds+=r['ticks']/60
        tally[r['arm']][r['outcome']]+=1
        different[(tuple(float(f) for f in factors),income,j['seconds'])]+=1
        if len(rows)>250 and (idx+1)%100==0:print(key,idx+1,'checked',flush=True)
    result=dict(batch=key,plan=sha(root/'plan.json'),report=sha(root/'report.json'),engine=p['engine'],
                models=p['models'],matches=len(rows),invalid=invalid,distinct_commands=len(unique),tally=dict(tally),
                peak=max_units,commands=total,frames=frames,game_seconds=round(game_seconds,2),
                simulation=round(env_seconds,2),verification=round(verify_seconds,2),
                rooms=[dict(factors=k[0],income=k[1],horizon=k[2],n=v) for k,v in sorted(different.items())])
    arena.write(root/'trace_audit.json',result)
    print('checked',key,len(rows),'invalid',len(invalid),flush=True)
    return result


def collect(complete=False,force=False):
    summaries=[]
    for path in sorted(ARENA.glob('sea_*')):
        if not (path/'plan.json').is_file():continue
        if not (path/'report.json').exists():
            if complete:raise ValueError(('Pending',path))
            continue
        file=path/'trace_audit.json'
        if not file.exists() or force:summary=audit(path.name)
        else:
            summary=arena.read(file)
            if summary['report']!=sha(path/'report.json') or summary['plan']!=sha(path/'plan.json'):
                raise ValueError('Inputs changed')
        summaries.append(summary)
    a=sum(i['matches'] for i in summaries)
    bad=sum(len(i['invalid']) for i in summaries)
    print('batches',len(summaries),'games',a,'invalid',bad)
    if complete:
        fog=arena.read(ARENA/'sea_fog/report.json')
        probe=arena.read(ARENA/'sea_probe/report.json')
        if not all(r['same'] for r in fog['rows']+probe['rows']):raise ValueError('Hidden-state difference')
        if (not probe['probe'] or not sum(t['shadow_sites'] for t in probe['rows']) or
                any(fog[k]!=probe[k] for k in ('cross','policy','forecast','arm'))):
            raise ValueError('Invalid probe')
        for r in probe['rows']:
            for variant in ('control','idle'):
                streams=[]
                for n in ('sea_fog','sea_probe'):
                    d=ARENA/n/(str(r['map'])+'-'+variant)
                    streams.append(command_hash(d/arena.read(d/'result.json')['replay']))
                if streams[0]!=streams[1]:raise ValueError('Probe changed play')
        arena.write(ARENA/'sea_inventory.json',dict(sets=summaries,games=a,bad=bad,fog=fog,probe=probe))


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--complete',action='store_true')
    p.add_argument('--force',action='store_true')
    args=p.parse_args()
    collect(args.complete,args.force)
