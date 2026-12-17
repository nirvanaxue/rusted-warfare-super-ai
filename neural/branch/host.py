"""Isolated match sampling with the 0.2.3 decision code. Unmodified RWX save format."""
from __future__ import annotations
from collections import Counter
from concurrent.futures import ThreadPoolExecutor,as_completed
from pathlib import Path
import sys,os,subprocess,time,json,shutil,argparse
from ..field import arena,b,sha,verified,TOWN_RIVALS
from .series import ROOT,A,BASE,ENGINE,schedule,put
HERE=Path(__file__).parent
HOST=ROOT/'sampler'
OLD=A/'build/town_roomX24/classes'
WEIGHTS={**arena.read(A/'town_follow.json')['files'],'clash':'clash3/clash.bin'}
def compile_host():
    bins=HOST/'classes'
    bins.mkdir(parents=True,exist_ok=True)
    java,lib=arena.paths()
    text=(b.HOME/'desktop/src/main/kotlin/io/github/rwx/headless/TrainingMain.kt').read_text('utf8')
    anchor='            session.step()\n            if (engine.currentTick == 20)'
    if text.count(anchor)!=1:raise ValueError('host')
    out=HOST/'TrainingMain.kt'
    out.write_text(text.replace(anchor,'            session.step()\n            com.corrodinggames.rts.game.ai.custom.training.Harvest.step()\n            if (engine.currentTick == 20)'),'utf8',newline='\n')
    repo=Path(os.environ['GRADLE_USER_HOME'])/'caches/modules-2/files-2.1'
    deps=[next((repo/'org.jetbrains.kotlin'/k/'2.4.20').glob('*/*.jar'))for k in ('kotlin-compiler-embeddable','kotlin-script-runtime')]
    cp=lambda *args:os.pathsep.join(map(str,args))
    subprocess.run([java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',cp(OLD,lib/'*'),'-d',bins,HERE/'Harvest.java'],check=True)
    # Resolve TrainingMain's internal desktop references from the original module.
    deps_cp=cp(bins,*lib.glob('*.jar'))
    subprocess.run([java,'-Xmx1400m','-cp',cp(*deps,lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect',
        '-jvm-target','25','-Xfriend-paths='+str(next(lib.glob('desktop-*.jar'))),'-classpath',deps_cp,'-d',bins,out],check=True)
    put(HOST/'build.json',dict(classes=b.fingerprint(bins),entry=sha(out),source=sha(HERE/'Harvest.java')))
def spec(mi,seat,seed,side,seconds,opponent='v021',custom=None):
    return dict(map=mi,seat=seat,side=side,seed=seed,opponent=opponent,seconds=seconds,
                path='maps/skirmish/'+(custom['name'] if custom else b.MAPS[mi]),layout=custom)
def options(loc,info,classes,arm=None,sampler=False,duration=0):
    idx=[0,info['seat']];team=idx[info['side']];other=idx[1-info['side']]
    opts=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',f"-Drwai.secondSeat={info['seat']}",
        f'-Dct3.seconds={duration or info["seconds"]}',f'-Dfield.seed={info["seed"]*101+info["map"]*11+info["side"]}',
        f'-Dfield.mode.{team}={arm or schedule.key(BASE)}',f'-Dct3.rival.{team}={other}', '-Dfield.clock=900',
        f'-Dfield.mode.{other}={TOWN_RIVALS[info["opponent"]]}',f'-Dfield.quiet.{other}=true',f'-Dct3.rival.{other}={team}',
        f'-Dharvest.side={team}']
    for k,v in WEIGHTS.items():opts.append(f'-Dfield.net.{k}={A/"weights"/v}')
    args=arena.launch_arguments(loc,income=2.5)
    if info.get('layout'):
        from ..layouts import ASSETS
        args=[f'-Drwx.assetsDir={ASSETS}' if s.startswith('-Drwx.assetsDir=') else s for s in args]
    k=args.index('-cp')+1
    args[k]=os.pathsep.join([*([str(HOST/'classes')] if sampler else []),str(classes),args[k]])
    return args[:1]+opts+args[1:]
def play(folder,info):
    dest=folder/'done.json'
    if dest.is_file():return arena.read(dest)
    folder.mkdir(exist_ok=True)
    put(folder/'job.json',info)
    if not (folder/'engine.json').exists():
        if (folder/'starts.txt').exists():raise ValueError(f'unfinished sample {folder}')
        args=options(folder,info,OLD,sampler=True)
        args += [info['path'],'crimson-ii','crimson-ii',str(info['seed']),str(info['seconds']),'0']
        with (folder/'engine.log').open('wb')as stream:
            if subprocess.run(args,stdout=stream,stderr=subprocess.STDOUT,cwd=folder,timeout=900).returncode:raise ValueError(f'match failed {folder.name}')
    result=arena.read(folder/'engine.json')
    launch=lambda loc:options(loc,info,OLD)
    if not verified(folder,result,launch):raise ValueError(f'bad replay {folder.name}')
    if result['fog']!='line-of-sight' or result['team_income_factors']!=[1,1] or result['income']!=2.5:raise ValueError('rules')
    points={}
    if (folder/'starts.txt').exists():
        for rec in (folder/'starts.txt').read_text().splitlines():
            vals=list(map(int,rec.split()))
            points[str(vals[0])]=[vals,sha(folder/('fork-%d.gz'%vals[0]))]
    doc=dict(job=info,count=len(points),points=points,replay=sha(folder/result['replay']),verified=True,ticks=result['ticks'])
    arena.write(dest,doc)
    return doc
def collect(name,items,workers=4):
    root=ROOT/name;root.mkdir(exist_ok=True)
    if b.fingerprint(OLD)!=ENGINE:raise ValueError('source drift')
    host=arena.read(HOST/'build.json')
    if b.fingerprint(HOST/'classes')!=host['classes']:raise ValueError('launcher drift')
    models={k:sha(A/'weights'/v)for k,v in WEIGHTS.items()}
    put(root/'plan.json',dict(engine=ENGINE,host=host,models=models,rooms=items))
    rows=[];start=time.monotonic()
    with ThreadPoolExecutor(max_workers=workers)as pool:
        tasks=[pool.submit(play,root/('room%03d'%i),s)for i,s in enumerate(items)]
        for future in as_completed(tasks):
            rows.append(future.result())
            status=dict(done=len(rows),total=len(items),snapshots=sum(r['count']for r in rows),elapsed=round(time.monotonic()-start,1))
            arena.write(root/'status.json',status)
            print(status,flush=True)
def schedule_for(name):
    if name=='stocks':
        return [spec(i,1,816322+i*137,s,1260) for i in (4,3,12,20,1,23,22,45,6,17,24,11,2,15,5,35)for s in [0,1]]
    if name=='districts':
        return [spec(r['id'],r['seat'],412963+r['id'],s,1100,custom=r) for r in arena.read(A/'x_rematch.json') for s in [0,1]]
    if name=='reserve':
        return [spec(i,1,317061+i,s,1080)for i in (0,25,31,33,37,38,39,18)for s in (0,1)]
    raise ValueError(name)
if __name__=='__main__':
    if sys.argv[1]=='build':compile_host()
    else:collect(sys.argv[1],schedule_for(sys.argv[1]),int(sys.argv[2]))
