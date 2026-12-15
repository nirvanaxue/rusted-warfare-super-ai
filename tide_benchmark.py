"""Crimson II local challenge league. Only isolated native matches. See report for split definitions."""
from __future__ import annotations
import argparse
import collections
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from unittest.mock import patch
import arena

BASE = "crimson:6:5:500:900"
POLICIES = dict(old=BASE, new="crimson-ii", plus="crimson-ii-plus", subsidy="crimson-ref-plus",
                guard="land-guarded:6:5:500:900", mech="land-player-mech-advance:6:5:500:900", mixed=arena.BASE)
SCALE = {"crimson-ii-plus":1.5,"crimson-ref-plus":1.5,"native-max":3.7}
ROOT=arena.ROOT
SRC=ROOT/'overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training'
HOME=arena.paths()[1].parents[3]
MAPS=sorted(p.name for p in (HOME/'assets/maps/skirmish').glob('*.tmx'))
DEV=[3,4,6,8,0,11,15,22,24,38]
EXTRA=[1,2,5,7,9,14,16,17,19,23,27,30,35,41,44,45]
HOLD=[i for i in range(len(MAPS)) if i not in DEV+EXTRA]
GROUPS={'dev':DEV,'extra':EXTRA,'holdout':HOLD,'all':list(range(len(MAPS)))}

def policy(label):
    return POLICIES.get(label,label)

def plan(args):
    jobs=[]
    maps=GROUPS.get(args.maps)
    if maps is None: maps=list(map(int,args.maps.split(',')))
    for i in maps:
        for income in map(float,args.income.split(',')):
            for opponent in args.against.split(','):
                for seed in map(int,args.seeds.split(',')):
                    for side in map(int,args.sides.split(',')):
                        for candidate in args.policies.split(','):
                            name='maps/skirmish/'+MAPS[i]
                            seats=[policy(candidate),policy(opponent)]
                            if side: seats.reverse()
                            if seats[0]==seats[1] and not args.mirror:continue
                            match=arena.spec(name,*seats,seed,args.seconds,income=income,wall_seconds=240)
                            jobs.append(dict(map=i,side=side,opponent=opponent,policy=candidate,match=match))
    return jobs

def compile_sources(folder, lab):
    javac,lib=arena.paths()
    java_sources=list(SRC.glob('*.java'))
    dest=folder/'sources'
    dest.mkdir()
    for file in java_sources:shutil.copy2(file,dest/file.name)
    if lab:
        from tide_fixtures import inject
        inject(dest)
    out=folder/'classes'
    out.mkdir()
    with (folder/'compile.log').open('wb') as log:
        result=subprocess.run([javac.with_name('javac.exe'),'-encoding','UTF-8','-proc:none',
            '-cp',str(lib/'*'),'-d',out,*dest.glob('*.java')],stdout=log,stderr=subprocess.STDOUT)
    if result.returncode:
        raise RuntimeError((folder/'compile.log').read_text(encoding='utf8',errors='replace')[-2500:])
    return out

def fingerprint(classes):
    h=hashlib.sha256(arena.engine_fingerprint().encode())
    if classes:
        for f in sorted(classes.rglob('*.class')):
            h.update(f.read_bytes())
    return h.hexdigest()

def run(args):
    root=arena.RUNS/("tide-"+args.run)
    root.mkdir(exist_ok=False)
    jobs=plan(args)
    if not jobs:raise ValueError("Empty plan")
    classes=compile_sources(root,args.lab) if args.source or args.lab else None
    engine=arena.engine_fingerprint()
    before=fingerprint(classes)
    arena.write(root/'plan.json',dict(jobs=jobs,fingerprint=before,base=engine,config=vars(args),maps=MAPS))
    native=arena.launch_arguments
    def launch(directory,**kw):
        a=native(directory,**kw)
        i=a.index('-cp')
        if classes:a[i+1]=str(classes)+os.pathsep+a[i+1]
        job=jobs[int(directory.name.split('-')[-1])]
        opts=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC']
        seat=getattr(args,'second_seat',1)
        opts.append(f"-Drwai.secondSeat={seat}")
        if args.style:opts.append(f"-Dtide.style.{seat if job['side'] else 0}={args.style}")
        if args.lab:opts.append("-Dtide.drill="+str(root/"drill.tsv"))
        return a[:1]+opts+a[1:]
    def play(index):
        item=jobs[index]
        spec=item['match']
        side=item['side']
        me=spec['policies'][side]
        loc=arena.job(root,index)
        r=arena.run_match(spec,loc)
        row=dict(index=index,policy=item['policy'],opponent=item['opponent'],side=side,
                 map=item['map'],seed=spec['seed'],income=spec.get('income',1))
        if r['status']!='valid':return dict(row,outcome='error',reason=r['reason'])
        txt=(loc/'engine.log').read_text(encoding='utf-8',errors='replace')
        expected=[SCALE.get(name,1) for name in spec['policies']]
        got=r.get("team_income_factors",[1,1])
        if (any(abs(a-b)>.0001 for a,b in zip(got,expected)) or r["start_credits"]!=[4000,4000]
             or r["fog"]!="line-of-sight" or r["income"]!=row["income"] or r["peace_seconds"]!=0
             or r["map"]!=spec["map"] or r["seed"]!=row["seed"] or "Exception in thread" in txt):
            return dict(row,outcome='error',reason='match validation failed')
        outcome=r['outcome']
        if outcome=='win' and side!=r['winner']:outcome='loss'
        seat=getattr(args,'second_seat',1)
        if seat!=1 and r.get("seats")!=[0,seat]:return dict(row,outcome='error',reason='wrong seats')
        actual=seat if side else 0
        flags=re.search(rf'RWAI_SIEGE team={actual} island_opening=(\w+) connected_pools=(\d+/\d+)',txt)
        if me.startswith('crimson-ii') and f'TIDE_RULES team={actual}' not in txt and (not flags or flags[1]!='true'):
            return dict(row,outcome='error',reason='not activated')
        row.update(outcome=outcome,seconds=round(r['ticks']/60,1),wall=r['wall_seconds'],
                   island=flags[1]=='true' if flags else None,connected=flags[2] if flags else None,
                   peak=r['peak_units'][side],end=[r['end_units'][side],r['end_units'][1-side]],
                   cash=round(r['end_credits'][side]),factors=got)
        if args.trace or args.verify or args.audit_fail and outcome!='win':
            row['replay_ok']=arena.verify_replay(loc,r,trace=args.trace or args.audit_fail and outcome!='win')
        return row
    rows={}
    counts=collections.defaultdict(collections.Counter)
    with patch.object(arena,'launch_arguments',launch),ThreadPoolExecutor(max_workers=args.workers) as pool:
        tasks=[pool.submit(play,i) for i in range(len(jobs))]
        for task in as_completed(tasks):
            r=task.result()
            rows[r['index']]=r
            counts[r['policy']][r['outcome']]+=1
            if len(rows)%8==0 or len(rows)==len(jobs):
                for retry in range(10):
                    try:
                        arena.write(root/'status.json',dict(completed=len(rows),scheduled=len(jobs),counts=counts))
                        break
                    except PermissionError:time.sleep(.1)
                print(args.run,len(rows),'/',len(jobs),json.dumps(counts),flush=True)
            if r['outcome']=='error' or r.get('replay_ok')==False: print('check',r,flush=True)
    if before!=fingerprint(classes):raise RuntimeError('engine changed')
    report=dict(fingerprint=before,counts=counts,rows=[rows[i] for i in sorted(rows)])
    arena.write(root/'report.json',report)
    return int(any(r['outcome']=='error' or r.get('replay_ok')==False for r in rows.values()))

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument("run")
    p.add_argument("--maps",default="3,4,6")
    p.add_argument("--against",default="old,rush,boom,air-raid,impossible")
    p.add_argument("--policies",default="new,plus")
    p.add_argument("--income",default="2.5")
    p.add_argument("--seconds",type=int,default=1100)
    p.add_argument("--seeds",default="40903")
    p.add_argument("--sides",default="0,1")
    p.add_argument("--second-seat",type=int,default=1,choices=range(1,10))
    p.add_argument("--workers",type=int,default=6)
    p.add_argument("--style",default="")
    for flag in ('verify','trace','source','lab','mirror','audit-fail'):
        p.add_argument('--'+flag,action="store_true")
    a=p.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9_-]+',a.run):p.error('run name')
    raise SystemExit(run(a))
