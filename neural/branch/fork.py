"""Native save branches. All branches are compared to no change, with a final replay of the control."""
from __future__ import annotations
from .host import *
from ..field import change
from concurrent.futures import ThreadPoolExecutor,as_completed
import hashlib,random

def build(version,probe=False):
    source=A/'build/town_roomX24/sources'
    stage=ROOT/('sim'+version);stage.mkdir(exist_ok=False)
    bins=stage/'classes';bins.mkdir()
    java,lib=arena.paths()
    for f in ['TrainingStrategy','AiContext','CrimsonForce']:
        shutil.copyfile(source/(f+'.java'),stage/(f+'.java'))
    for f in ['ForkDriver']:
        shutil.copyfile(HERE/(f+'.java'),stage/(f+'.java'))
    change(stage/'AiContext.java','private static final int STAGE=Integer.getInteger("town.offset",0);','')
    change(stage/'AiContext.java','return STAGE+GameEngine.getInstance().currentTick;','return Integer.getInteger("town.offset",0)+GameEngine.getInstance().currentTick;')
    if probe:
        change(stage/'TrainingStrategy.java','                force.update(context, own.stream()', '''                if(context.team().teamId==Integer.getInteger("harvest.side",0)){
                    var v=Clash.center(own,visible,home,null);
                    if(v!=null){
                        Clash state=new Clash(own,visible,home,v);
                        ForkDriver.observe(context.tick(),state.x,3,state.friends,state.foes);
                        if(ForkDriver.forced()==1 && com.corrodinggames.rts.gameFramework.GameEngine.getInstance().currentTick<190){
                            for(var u:state.friends)if(Clash.mobile(u)){context.orders().move(home.x,home.y,u);ForkDriver.sent();}
                            return;
                        }
                    }
                }
                force.update(context, own.stream()''')
    elif version.startswith('E'):
        from .midgame import inject
        inject(stage)
    else:
        from .wiring import attach
        attach(stage,source)
    cp=lambda *paths:os.pathsep.join(map(str,paths))
    subprocess.run([java.with_name('javac.exe'),'-encoding','UTF-8','-proc:none','-cp',cp(OLD,lib/'*'),'-d',bins,*stage.glob('*.java')],check=True)
    entry=b.HOME/'desktop/src/main/kotlin/io/github/rwx/headless/TrainingMain.kt'
    s=entry.read_text('utf8')
    a='        val rates = teams.map { it.spectatorEnergyFactor }'
    if s.count(a)!=1:raise RuntimeError('invalid entry')
    s=s.replace(a,'''        if(System.getProperty("fork.dir")!=null) {
            com.corrodinggames.rts.game.ai.custom.training.ForkDriver.run(engine) { session.step() }
            return
        }
'''+a)
    driver=stage/'TrainingMain.kt';driver.write_text(s,'utf8',newline='\n')
    earlier=ROOT/'simP1'
    if version!='P1' and (earlier/'TrainingMain.kt').is_file() and sha(driver)==sha(earlier/'TrainingMain.kt'):
        shutil.copytree(earlier/'classes/io',bins/'io',dirs_exist_ok=True)
        put(stage/'build.json',dict(classes=b.fingerprint(bins),original=ENGINE,sources={f.name:sha(f) for f in stage.iterdir()if f.is_file()}))
        return
    repo=Path(os.environ['GRADLE_USER_HOME'])/'caches/modules-2/files-2.1'
    deps=[next((repo/'org.jetbrains.kotlin'/k/'2.4.20').glob('*/*.jar'))for k in ('kotlin-compiler-embeddable','kotlin-script-runtime')]
    subprocess.run([java,'-Xmx1400m','-cp',cp(*deps,lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect',
        '-jvm-target','25','-Xfriend-paths='+str(next(lib.glob('desktop-*.jar'))),'-classpath',cp(bins,*lib.glob('*.jar')),'-d',bins,driver],check=True)
    put(stage/'build.json',dict(classes=b.fingerprint(bins),original=ENGINE,sources={f.name:sha(f) for f in stage.iterdir()if f.is_file()}))
def room(folder,original,version,requests,limit=1800,opts=()):
    src=arena.read(original/'done.json')
    game=src['job'];bins=ROOT/('sim'+version)/'classes'
    folder.mkdir(parents=True,exist_ok=True)
    msg=''.join(' '.join(map(str,row))+'\n'for row in requests)
    put(folder/'plan.json',dict(infile=sha(original/'done.json'),version=version,limit=limit,requests=msg,opts=opts if isinstance(opts,list)else list(opts)))
    if (folder/'complete.json').exists():
        out=arena.read(folder/'complete.json')
        if out['sha']!=sha(folder/'fork.tsv'):raise ValueError('results changed')
        return out
    for tick,*actions in requests:
        if sha(original/f'fork-{tick}.gz')!=src['points'][str(tick)][1]:raise ValueError('state mismatch')
    (folder/'requests.txt').write_text(msg,'utf8')
    args=options(folder,game,OLD,duration=3600)
    if version.startswith('E'):
        from .midgame import SOURCE
        branch=A/'build'/('town_roomX'+SOURCE)/'classes'
        args[args.index('-cp')+1]=str(branch)+os.pathsep+args[args.index('-cp')+1]
    k=args.index('-cp')+1;args[k]=str(bins)+os.pathsep+args[k]
    args[1:1]=[f'-Dfork.dir={original}',f'-Dfork.limit={limit}',*opts]
    args += [game['path'],'crimson-ii','crimson-ii',str(game['seed']),str(game['seconds']),'0']
    start=time.monotonic()
    with (folder/'engine.log').open('wb')as log:
        rc=subprocess.run(args,cwd=folder,stdout=log,stderr=subprocess.STDOUT,timeout=1200).returncode
    if rc:raise ValueError(f'{folder} exited {rc}')
    rows=[s.split('\t')for s in (folder/'fork.tsv').read_text('utf8').splitlines()]
    counts=Counter()
    for tick,*acts in requests:
        q=[r for r in rows if int(r[0])==tick]
        if not q:raise ValueError(f'missing tick {tick}')
        if any(r[1]=='SKIP'for r in q):counts['skip']+=1;continue
        if len(q)<2 or q[0][1]!='0' or q[-1][1]!='0' or any(len(r)!=13 for r in q):raise ValueError('bad contract')
        if any(tuple(r[2:6]+r[7:9])!=tuple(q[0][2:6]+q[0][7:9])for r in q):counts['mismatch']+=1;continue
        if q[0]!=q[-1]:counts['drift']+=1;continue
        counts['good']+=1
        counts['branches']+=len(q)-1
    doc=dict(counts=counts,seconds=round(time.monotonic()-start,2),sha=sha(folder/'fork.tsv'))
    arena.write(folder/'complete.json',doc);return doc
if __name__=='__main__':
    operation,version=sys.argv[1:3]
    if operation in ('probe','build'):build(version,operation=='probe')
    if operation=='probe':
        print(room(ROOT/('probe'+version),ROOT/'stocks/room000',version,[[t,0,1,0] for t in (3750,5550,9600,15150)]))
