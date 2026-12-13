"""Check original game files without rewriting any old replay reports."""
from pathlib import Path
import sys,shutil,hashlib,os
import arena
from concurrent.futures import ThreadPoolExecutor,as_completed

root=arena.RUNS/'tide-reader-check'
root.mkdir(exist_ok=True)
groups=sys.argv[1:]
jobs=[]
for group in groups:
    folder=arena.RUNS/('tide-'+group)
    report=arena.read(folder/'report.json')
    for row in report['rows']:
        if group=='release-maps' or not row.get('replay_ok') or group=='release-equal' and row['map']==0:
            jobs.append((group,row['index']))
start=arena.engine_fingerprint()
orig=arena.launch_arguments
def launch(*a,**kw):
    args=orig(*a,**kw)
    return args[:1]+['-XX:ActiveProcessorCount=2','-XX:+UseSerialGC']+args[1:]
arena.launch_arguments=launch
def check(j):
    group,i=j
    src=arena.job(arena.RUNS/('tide-'+group),i)
    result=arena.read(src/'result.json')
    out=arena.job(root/group,i)
    (out/'replays').mkdir(exist_ok=True,parents=True)
    shutil.copyfile(src/result['replay'],out/result['replay'])
    sha=hashlib.sha256((src/result['replay']).read_bytes()).hexdigest()
    verified=arena.verify_replay(out,result)
    return {'run':group,'index':i,'sha256':sha,'ok':verified}
rows=[]
with ThreadPoolExecutor(max_workers=7) as pool:
    todo=[pool.submit(check,j) for j in jobs]
    for future in as_completed(todo):
        row=future.result()
        rows.append(row)
        if not row['ok']:print('failed',row,flush=True)
        if len(rows)%16==0 or len(rows)==len(jobs):
            print(len(rows),len(jobs),sum(x["ok"] for x in rows),flush=True)
            arena.write(root/'status.json',{'completed':len(rows),'total':len(jobs),'passed':sum(x['ok'] for x in rows)})
assert start==arena.engine_fingerprint()
arena.write(root/'report.json',{'engine':start,'rows':sorted(rows,key=lambda x:(x["run"],x['index']))})
