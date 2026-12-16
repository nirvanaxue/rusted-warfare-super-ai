"""Isolated native 1v1 rollouts, replay checks and immutable splits. Run with Python 3.12."""
import argparse
import collections
import hashlib
import json
import os
from pathlib import Path
import re
import random
import shutil
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from unittest.mock import patch

import arena
import replay_orders as ro
import tide_benchmark as b

DEV = {3, 6, 11, 12, 20, 21, 23, 38, 39}
TEST = {1, 8, 13, 16, 19, 28, 29, 34, 44, 46}
FAMILIES = [(20,21),(22,40),(28,29),(33,43),(34,44),(37,45),(38,39)]
PROBE = (3,6,12,19,22,38,20,23,11,26,35,27,29,40,48)
ROOT = arena.RUNS / 'ct3'


def sha(path):
    with path.open('rb') as f:
        h=hashlib.sha256()
        for chunk in iter(lambda:f.read(1048576),b''):
            h.update(chunk)
        return h.hexdigest()


def command_hash(path):
    count, digest = 0, hashlib.sha256()
    with path.open('rb') as f:
        if ro.utf(f) != 'rustedWarfareReplay' or ro.fields(f,'ii')[1] != 96:
            raise ValueError('Unexpected replay')
        ro.utf(f)
        ro.value(f,'?')
        while True:
            key, payload = ro.block(f)
            if key == 'end':
                break
            if key == 'rc':
                block = payload.getvalue()
                digest.update(len(block).to_bytes(4,'big') + block)
                count += 1
    if count != ro.play_local.replay_metadata(path)['commands']:
        raise ValueError('Trailer command count')
    return count, digest.hexdigest()


def freeze():
    if len(b.MAPS) != 49 or DEV & TEST:
        raise ValueError('Unexpected map pool')
    rows = []
    for i,name in enumerate(b.MAPS):
        family = next((a for a,z in FAMILIES if i in (a,z)), i)
        part = 'test' if i in TEST else 'dev' if i in DEV else 'train'
        if family < i and part != rows[family]['split']:
            raise ValueError(name)
        rows.append(dict(id=i, name=name, sha=sha(b.HOME/'assets/maps/skirmish'/name),
                         family=family, split=part))
    path = Path(__file__).with_name('maps.json')
    if not path.exists():
        arena.write(path,rows)
    if arena.read(path) != rows:
        raise ValueError('Pinned map hashes or split changed')
    return rows


def schedule(args, maps):
    if args.split == 'probe':
        ids = PROBE
    elif args.split == 'seats':
        ids = [12,20,23]
    else:
        ids = [m['id'] for m in maps if m['split'] in args.split.split('+')]
    if args.subset:
        chosen=list(map(int,args.subset.split(',')))
        if not set(chosen)<=set(ids): raise ValueError('Map outside requested partition')
        ids=chosen
    jobs = []
    draw={}
    if args.league:
        if args.split!='train' or args.mode!='shadow' or args.budget!='sample' or not args.frozen:
            raise ValueError('League needs a frozen budget opponent in a training batch')
        rng=random.Random(args.seed)
        rng.shuffle(ids)
        ids=ids[:20]
        if len(ids)!=20: raise ValueError('Twenty paired fixtures required')
        rivals=['history']*6+['ref110','ref110','new','new','old']+['bastion']*3+['guard','mech']+['early']*4
        rng.shuffle(rivals)
        draw=dict(zip(ids,rivals))
    for i in ids:
        for k,opp in enumerate([draw[i]] if args.league else args.opponents.split(',')):
            for side in (0,1):
                seat = (5 if i==23 else 3) if args.split=='seats' else 1
                players = ['crimson-ii', b.policy('new' if opp in ('frozen','history','early') else opp)]
                if args.teacher110:
                    players[0]='ref110'
                if side:
                    players.reverse()
                match = arena.spec('maps/skirmish/'+b.MAPS[i], *players, seed=args.seed+k,
                                   seconds=args.seconds, income=args.income, wall_seconds=600)
                jobs.append(dict(map=i, split=maps[i]['split'], side=side, seat=seat,
                                 opponent=opp, match=match))
    return jobs


def validate(events, team, mode):
    last = -1
    for actual,tick,label,pick,ok,lp,ns,actions in events:
        if actual!=team or tick<=last or not (0<=pick<len(actions) and 0<=label<len(actions)):
            raise ValueError('Bad choice')
        if len({tuple(a[:3]) for a in actions}) != len(actions):
            raise ValueError('Duplicate choices')
        if (mode=='shadow' or last<0) and label!=pick:
            raise ValueError('Teacher mismatch')
        if not all(len(a[4])==30 and all(-1.001<=v<=4.001 for v in a[4]) for a in actions):
            raise ValueError('Feature bounds')
        last = tick


def run(args):
    maps = freeze()
    jobs = schedule(args,maps)
    if not jobs or not re.fullmatch(r'[a-zA-Z0-9_-]+',args.name):
        raise ValueError('Invalid run')
    root = ROOT/args.name
    if ROOT.exists():
        used=sum(f.stat().st_size for f in ROOT.rglob('*') if f.is_file())
        if used+len(jobs)*16*1024**2 > 15*1024**3:
            raise RuntimeError('15 GiB pilot budget including estimated rollout space reached. Preserve all prior data.')
    recover = args.recover
    if recover:
        if (root/'report.json').exists():
            raise ValueError('Already complete')
        original = arena.read(root/'plan.json')
        classes = root/'classes'
    else:
        root.mkdir(parents=True,exist_ok=False)
        if args.archive or args.teacher110 or args.budget:
            from .teachers import generate
            with patch.object(b,'SRC',generate(root)):
                classes=b.compile_sources(root,False)
        else:
            classes = b.compile_sources(root,False)
    before = b.fingerprint(classes)
    weights = {}
    for label,path in [('actor',args.weights),('opponent',args.frozen),('early',args.early)]:
        if path:
            dst = root/(label+'.bin')
            if not recover:
                shutil.copyfile(path,dst)
            weights[label]=sha(dst)
    plan = dict(jobs=jobs,engine=before,base=arena.engine_fingerprint(),maps=maps,config=vars(args),
                models=weights,runner=sha(Path(__file__)),schema=1)
    if recover:
        for key in ('jobs','engine','base','maps','models','schema'):
            if original[key]!=plan[key]:
                raise ValueError('Recovery mismatch '+key)
        if original['config']['mode']!=args.mode:
            raise ValueError('Mode mismatch')
        if original['config'].get('route',False)!=args.route:
            raise ValueError('Route setting mismatch')
        for key in ('active','budget','teacher110','archive','tick','action','league'):
            if original['config'].get(key, -1 if key in ('tick','action') else None if key=='budget' else False)!=getattr(args,key):
                raise ValueError('Recovery setting mismatch '+key)
    else:
        arena.write(root/'plan.json',plan)
    native = arena.launch_arguments

    def launch(d,**kw):
        cmd=native(d,**kw)
        i=cmd.index('-cp')+1
        cmd[i]=str(classes)+os.pathsep+cmd[i]
        job=jobs[int(d.name.split('-')[-1])]
        seats=[0,job['seat']]
        team,other = seats[job['side']],seats[1-job['side']]
        opts=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',f"-Drwai.secondSeat={seats[1]}",
              f"-Dct3.seed={job['match']['seed']*997+job['map']}",f"-Dct3.seconds={args.seconds}",
              f"-Dct3.mode.{team}={args.mode}",f"-Dct3.rival.{team}={other}",
              f"-Dct3.weights.{team}={root/'actor.bin'}"]
        if args.route:
            opts.append(f'-Dct3.route.{team}=true')
        if args.active:
            opts.append(f'-Dct3.active.{team}=true')
        if args.budget:
            opts.extend([f'-Dbudget.mode.{team}={args.budget}',f'-Dbudget.net.{team}={root/"actor.bin"}',
                         f'-Dbudget.tick={args.tick}',f'-Dbudget.action={args.action}'])
        if job['opponent'] in ('history','early'):
            frozen='opponent' if job['opponent']=='history' else 'early'
            opts.extend([f'-Dct3.rival.{other}={team}',f'-Dbudget.mode.{other}=greedy',
                         f'-Dbudget.net.{other}={root/(frozen+".bin")}'])
        if job['opponent']=='frozen':
            opts.extend([f"-Dct3.mode.{other}=greedy",f"-Dct3.rival.{other}={team}",
                         f"-Dct3.weights.{other}={root/'opponent.bin'}"])
        return cmd[:1]+opts+cmd[1:]

    def play(index):
        job=jobs[index]
        loc=arena.job(root,index)
        if shutil.disk_usage(root).free < 20*2**30:
            raise RuntimeError('Low disk space')
        if recover and (loc/'result.json').exists():
            if arena.read(loc/'match.json')!=job['match']:
                raise ValueError('Different match on disk')
            r=arena.read(loc/'result.json')
        else:
            r=arena.run_match(job['match'],loc)
        if r['status']!='valid':
            raise ValueError((index,r))
        side=job['side']
        team=[0,job['seat']][side]
        txt=(loc/'engine.log').read_text('utf-8',errors='replace')
        # RWX only emits both multiplier fields if the literal crimson-ii policy is present.
        # Archived equal-income pairs require direct team telemetry and the reference room checks.
        factors=r.get('team_income_factors')
        narrow=(args.teacher110 and job['opponent']=='old' and args.budget=='shadow')
        if ((factors!=[1,1] and not (factors is None and narrow)) or r['start_credits']!=[4000,4000]
            or r['fog']!='line-of-sight' or r['income']!=args.income or r['peace_seconds']!=0
            or r['map']!=job['match']['map'] or r['seed']!=job['match']['seed']
            or r['seats']!=[0,job['seat']] or 'Exception in thread' in txt or 'CT3_FALLBACK' in txt
            or f'CT3_START {team} {args.mode} ' not in txt
            or job['opponent']=='frozen' and f"CT3_START {r['seats'][1-side]} greedy " not in txt):
            raise ValueError(f"Room or controller mismatch {loc}")
        raw=[json.loads(line[4:]) for line in txt.splitlines() if line.startswith('CT3 [')]
        events=[e for e in raw if e[0]==team]
        validate(events,team,args.mode)
        if args.budget:
            steps=[json.loads(line[6:]) for line in txt.splitlines() if line.startswith("BSTEP [")]
            commits=[list(map(int,line.split()[1:])) for line in txt.splitlines() if line.startswith("BCOMMIT ")]
            if job['opponent'] in ('history','early') and not any(e[0]!=team for e in steps):
                raise ValueError('Missing frozen decisions')
            steps=[e for e in steps if e[0]==team]
            commits=[e for e in commits if e[0]==team]
            if not steps or any(e[0]!=team or e[1]!=25+i*150 or not e[3][e[5]] or not e[3][e[6]]
                                for i,e in enumerate(steps)):
                raise ValueError(f'Invalid budget events {index}')
            if any(e[2][28]!=1 or abs(3*e[2][29]-args.income)>.0001 for e in steps):
                raise ValueError('Observation income mismatch')
            misses=[list(map(int,line.split()[1:])) for line in txt.splitlines() if line.startswith("BOUT ")]
            misses=[e for e in misses if e[0]==team]
            if factors is None:
                ref=arena.read(arena.job(ROOT/'teacher1',index)/'result.json')
                if (ref['team_income_factors']!=[1,1] or any(ref[k]!=r[k] for k in
                    ('start_units','seed','map','start_credits','seats','fog','income','peace_seconds'))
                    or any(e[2][28]!=1 for e in steps)):
                    raise ValueError('Missing archived-room evidence')
            arena.write(loc/'budget.json',dict(steps=steps,commits=commits,misses=misses))
        blocked=re.findall(r'^CT3_MASK \d+ (\d+) (true|false)',txt,re.M)
        if recover and (loc/'events.json').exists():
            if arena.read(loc/'events.json')!=events:
                raise ValueError('Inconsistent recovered events')
        else:
            arena.write(loc/'events.json',events)
        outcome=r['outcome']
        if outcome=='win' and side!=r['winner']:
            outcome='loss'
        path=loc/r['replay']
        issue=None
        try:
            commands,digest=command_hash(path)
        except ValueError as error:
            commands,digest,issue=0,None,str(error)
        start=time.monotonic()
        log=loc/'replay-check.log'
        if recover and log.exists():
            check=log.read_text('utf-8',errors='replace')
            verified=('RWAI_REPLAY_OK' in check and 'end of replay block found' in check
                      and "checksums don't match" not in check and "This replay might be out of sync" not in check)
        else:
            verified=arena.verify_replay(loc,r)
        row=dict(index=index, map=job['map'], side=side, split=job['split'], opponent=job['opponent'],
                 outcome=outcome, ticks=r['ticks'], wall=r['wall_seconds'], commands=commands,
                 public=f'CT3_START {team} {args.mode} public' in txt, replay_ok=verified and not issue,
                 issue=issue, native_check=verified, excluded=sum(int(n) for n,_ in blocked),
                 direct_factors=factors is not None,
                 budget_sha=sha(loc/'budget.json') if args.budget else None,
                 no_route=sum(flag=='true' for _,flag in blocked),
                 verification_seconds=round(time.monotonic()-start,3), replay_sha=sha(path),
                 events_sha=sha(loc/'events.json'), command_sha=digest, decisions=len(events),
                 multi=sum(len(e[-1])>1 for e in events), changed=sum(e[2]!=e[3] for e in events),
                 rejected=sum(not e[4] for e in events), max_candidates=max([len(e[-1]) for e in events]+[0]))
        if args.split=='probe':
            ref=arena.RUNS/'neural-p0/1'/("case-%02d-%d"%(job['map'],side))
            if arena.read(ref/'match.json')!=job['match']:
                raise ValueError('Probe specifications differ')
            row['same']=command_hash(ref/r['replay'])==(commands,digest)
        return row

    started=time.monotonic()
    rows=[]
    with patch.object(arena,'launch_arguments',launch), ThreadPoolExecutor(args.workers) as ex:
        futures=[ex.submit(play,i) for i in range(len(jobs))]
        for f in as_completed(futures):
            row=f.result()
            rows.append(row)
            if len(rows)%10==0 or len(rows)==len(jobs):
                progress=dict(done=len(rows), total=len(jobs), valid=sum(m['replay_ok'] for m in rows),
                              choices=sum(m['multi'] for m in rows), elapsed=round(time.monotonic()-started,1))
                print(progress,flush=True)
                arena.write(root/'status.json',progress)
    if b.fingerprint(classes)!=before or any(sha(root/(k+'.bin'))!=v for k,v in weights.items()):
        raise ValueError('Build changed')
    rows.sort(key=lambda r:r['index'])
    counts=collections.Counter(m['outcome'] if m['replay_ok'] else 'unverified' for m in rows)
    summary=dict(outcomes=counts,elapsed=time.monotonic()-started,public=sum(m['public'] for m in rows),
                 identical=sum(m.get('same',False) for m in rows),max_candidates=max(m['max_candidates'] for m in rows),
                 **{key:sum(m[key] for m in rows) for key in ('decisions','multi','changed','rejected','commands')})
    arena.write(root/'report.json',dict(plan=sha(root/'plan.json'),summary=summary,rows=rows,
                                       recovered=recover,audit_runner=sha(Path(__file__))))
    print(summary)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('name')
    p.add_argument('split',choices=['probe','seats','train','train+dev','dev','test'])
    p.add_argument('mode',choices=['shadow','sample','greedy'])
    p.add_argument('--opponents',default='old')
    p.add_argument('--weights')
    p.add_argument('--recover',action='store_true')
    p.add_argument('--route',action='store_true')
    p.add_argument('--active',action='store_true')
    p.add_argument('--archive',action='store_true')
    p.add_argument('--teacher110',action='store_true')
    p.add_argument('--league',action='store_true')
    p.add_argument('--early')
    p.add_argument('--budget',choices=['shadow','greedy','sample','branch'])
    p.add_argument('--tick',type=int,default=-1)
    p.add_argument('--action',type=int,default=-1)
    p.add_argument('--subset')
    p.add_argument('--frozen')
    p.add_argument('--workers',type=int,default=6)
    p.add_argument('--seed',type=int,default=19273)
    p.add_argument('--seconds',type=int,default=180)
    p.add_argument('--income',type=float,default=2.5)
    args=p.parse_args()
    if args.league and not args.early: p.error('Need an early checkpoint')
    if args.budget in ('sample','greedy') and (not args.weights or args.mode!='shadow'):
        p.error('Budget actor requires separate weights and a passive expansion probe')
    if args.route and (args.mode!='greedy' or args.split!='dev'):
        p.error('Route ablation is restricted to development evaluation')
    if args.mode!='shadow' and not args.weights or 'frozen' in args.opponents and not args.frozen:
        p.error('missing model')
    run(args)
