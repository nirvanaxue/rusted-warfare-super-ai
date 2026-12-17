"""Read a map-stratified sample of the native fork replays independently from the scoring process."""
from __future__ import annotations
import sys,re,json,os,shutil,subprocess,random
from pathlib import Path
from .host import ROOT,A,arena,sha,OLD,options
def cases(dataset):
    root=ROOT/dataset
    plan=arena.read(root/'plan.json')
    chosen={}
    for job in plan['rooms']:
        d=root/job['id']
        if not (d/'complete.json').exists():continue
        inputs=ROOT/plan['source']/job['id']
        base=arena.read(inputs/'done.json')['job']
        actions={r[0]:r[1:] for r in job['scenarios']}
        for text in (d/'fork.tsv').read_text().splitlines():
            row=text.split('\t')
            if len(row)!=13 or int(row[12])<910:continue
            t,i=int(row[0]),int(row[1])
            if i in chosen or (i>0 and int(row[6])==0):continue
            idx=actions[t].index(i)+1
            tape=d/'replays'/f'fork-{t}-{idx}.replay'
            if tape.exists():chosen[i]=[d,tape,int(row[12]),base]
        if len(chosen)==7:break
    return chosen
def check(dataset,n,src,tape,ticks,job):
    dest=ROOT/'audit'/dataset/str(n)
    (dest/'replays').mkdir(exist_ok=True,parents=True)
    file=dest/'replays'/tape.name
    if not file.is_file():shutil.copyfile(tape,file)
    if sha(file)!=sha(tape):raise ValueError(tape)
    settings=re.sub('teamUnitCapHostedGame = "[0-9]+"','teamUnitCapHostedGame = "1000"',(src/'preferences.toml').read_text('utf8'))
    (dest/'preferences.toml').write_text(settings,'utf8')
    cmd=options(dest,job,OLD)+['--verify-replay',file.name,str(ticks)]
    proc=subprocess.run(cmd,cwd=dest,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=240)
    txt=proc.stdout.decode('utf8',errors='replace')
    (dest/'verify.log').write_bytes(proc.stdout)
    return dict(room=src.name,file=tape.name,hash=sha(tape),ticks=ticks,rc=proc.returncode,ok='RWAI_REPLAY_OK' in txt,
        checked=txt.count('checksums are matching'),errors=txt.count("checksums don't match"))
def run(data):
    results={}
    for dataset in data:
        results[dataset]={}
        for n,args in cases(dataset).items():
            report=check(dataset,n,*args);results[dataset][n]=report
            print(dataset,n,report['rc'],report['ok'],report['checked'],report['errors'],flush=True)
        arena.write(ROOT/'audit'/(dataset+'.json'),results[dataset])
if __name__=='__main__':run(sys.argv[1:])
