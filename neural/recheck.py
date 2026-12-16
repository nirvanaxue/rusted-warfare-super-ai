"""Re-run native replay verification with the recorded single-player cap, preserving the original failure."""
from concurrent.futures import ThreadPoolExecutor,as_completed
from pathlib import Path
import argparse
import gzip
import os
import re
import shutil
import subprocess
from .field import ARENA,arena,b,sha,command_hash
from .fieldstats import load_batch


def again(name,plan,row):
    d=arena.job(ARENA/name,row['index'])
    audit=d/'cap-recheck'
    info=audit/'receipt.json'
    data=arena.read(d/'result.json')
    replay=d/data['replay']
    if sha(replay)!=row['replay'] or sha(d/'engine.log')!=row['log']:raise ValueError('changed inputs')
    if info.exists():return arena.read(info)
    if command_hash(replay)!=(row['commands'],row['command_sha']): raise ValueError('Count or replay mismatch')
    original=(d/'engine.log').read_text('utf8',errors='replace')
    caps=set(re.findall(r'Unit cap is now: (\d+)',original))
    old=gzip.open(d/'verification.log.gz','rt',encoding='utf8',errors='replace').read()
    mismatch=re.findall(r"checksums don't match!!\s+.*?game frameNumber:(\d+)",old)
    limit=re.findall(r'Replay: Unit cap: (\d+)',old)
    if len(caps)!=1 or not mismatch or not limit:raise ValueError((name,d,'No evidence',caps,mismatch[:1],limit))
    cap=caps.pop()
    if cap==limit[-1]:raise ValueError('same limits')
    prefs=(d/'preferences.toml').read_text('utf8')
    before='teamUnitCapHostedGame = "'+limit[-1]+'"'
    if prefs.count(before)!=1 or 'teamUnitCapSinglePlayer = "'+cap+'"' not in prefs:raise ValueError('unknown preferences')
    (audit/'replays').mkdir(parents=True,exist_ok=True)
    (audit/'preferences.toml').write_text(prefs.replace(before,'teamUnitCapHostedGame = "'+cap+'"'),'utf8')
    dst=audit/'replays'/replay.name
    shutil.copyfile(replay,dst)
    if sha(dst)!=row['replay']:raise ValueError(dst)
    classes=ARENA/'build'/plan['build']/'classes'
    if b.fingerprint(classes)!=plan['engine']:raise ValueError('wrong engine')
    a=arena.launch_arguments(audit)
    k=a.index('-cp')+1
    a[k]=str(classes)+os.pathsep+a[k]
    if row['split'] in ('external','pilot'):
        from .layouts import ASSETS
        a=[f'-Drwx.assetsDir={ASSETS}' if q.startswith('-Drwx.assetsDir=') else q for q in a]
    args=a[:1]+['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',f"-Drwai.secondSeat={row['seat']}"]+a[1:]+[
              '--verify-replay',dst.name,str(data['ticks'])]
    proc=subprocess.run(args,cwd=audit,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=360)
    with gzip.open(audit/'replay.log.gz','wb',compresslevel=1) as fh:fh.write(proc.stdout)
    s=proc.stdout.decode('utf8',errors='replace')
    observed=re.findall(r'Replay: Unit cap: (\d+)',s)
    checked=(proc.returncode==0 and observed==[cap] and 'RWAI_REPLAY_OK' in s
             and 'end of replay block found' in s and "checksums don't match" not in s
             and 'This replay might be out of sync' not in s and sha(dst)==row['replay'])
    record=dict(name=name,index=row['index'],replay=row['replay'],engine=plan['engine'],recorded=cap,
                previous=limit[-1],first_mismatch=int(mismatch[0]),actual=observed,verified=checked,
                checksum_errors=s.count("checksums don't match"),evidence=sha(audit/'replay.log.gz'))
    arena.write(info,record)
    return record


def accepted(name,row):
    if row['verified']:return True
    p=arena.job(ARENA/name,row['index'])/'cap-recheck/receipt.json'
    if not p.exists():return False
    z=arena.read(p)
    return (z['verified'] and z['name']==name and z['index']==row['index'] and z['replay']==row['replay']
            and z['engine']==arena.read(ARENA/name/'plan.json')['engine'] and z['recorded']==z['actual'][0]
            and sha(p.parent/'replay.log.gz')==z['evidence'])


if __name__=='__main__':
    ap=argparse.ArgumentParser()
    ap.add_argument('runs',nargs='+')
    ap.add_argument('--workers',type=int,default=3)
    ap.add_argument('--partial',action='store_true')
    args=ap.parse_args()
    todo=[]
    for name in args.runs:
        plan,rows=load_batch(name,args.partial)
        todo.extend((name,plan,r) for r in rows if not r['verified'] and not r['reason'] and not accepted(name,r))
    print('Rechecking',len(todo),flush=True)
    with ThreadPoolExecutor(args.workers) as pool:
        for q in as_completed([pool.submit(again,*item) for item in todo]):
            z=q.result()
            print(z['name'],z['index'],z['recorded'],z['actual'],z['verified'],z['checksum_errors'],flush=True)
