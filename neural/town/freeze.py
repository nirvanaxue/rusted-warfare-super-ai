"""Read-only native replay observer. Save private stage inputs, not training features or a full game save."""
from __future__ import annotations
from pathlib import Path
import os,subprocess,shutil
from concurrent.futures import ThreadPoolExecutor
from .human import LOCAL,NAMES,verify
from ..field import arena,ARENA,b,sha

HOOK="""
        // Dump only requested frames of an existing recording, one file per observation.
        String times=System.getProperty("timeline.frames","");
        int frame=gameEngine.currentTick;
        if(frame%600==0 && (","+times+",").contains(","+frame+",")) {
            var file=new java.io.File(System.getProperty("launch.dir"),"private-"+frame+".txt");
            if(!file.exists())try(var w=new java.io.PrintWriter(file,java.nio.charset.StandardCharsets.UTF_8)) {
                w.println(frame+" "+com.corrodinggames.rts.game.PlayerTeam.k(0).credits+" "+com.corrodinggames.rts.game.PlayerTeam.k(1).credits);
                for(var u:com.corrodinggames.rts.game.units.BaseUnit.getGlobalUnitList()){
                    if(u.isDead || u.team==null || u.team.teamId<0 || u.transportContainer!=null || !(u instanceof OrderableUnit))continue;
                    w.println(u.team.teamId+" "+u.r().v()+" "+u.posX+" "+u.posY+" "+u.getUpgradeLevel()+" "+
                            u.buildProgress+" "+u.currentHealth+" "+u.shield+" "+u.maxHealth);
                }
            }catch(java.io.IOException ex){throw new IllegalStateException(ex);}
        }
"""
COURSE={'shore':[300,600,1200,1800,2400,3000,3600,3900,3960,4020,4050,4080],'big':[120,180,240,300,360,480,540,600,660,720,780,840,900]}
DEST=LOCAL/'fixture-reader'


def run(name):
    stage=LOCAL/name/'solo'
    context=DEST/name
    context.mkdir(exist_ok=True)
    (context/'replays').mkdir(exist_ok=True)
    src=stage/'replays/match.replay'
    output=context/'replays/match.replay'
    if not output.exists():shutil.copyfile(src,output)
    if sha(output)!=sha(src):raise ValueError('copy changed')
    shutil.copyfile(stage/'preferences.toml',context/'preferences.toml')
    times=','.join(str(q*60)for q in COURSE[name])
    args=arena.launch_arguments(context,income=2.5)
    args[1:1]=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',f'-Dtimeline.frames={times}']
    args[args.index('-cp')+1]=os.pathsep.join([str(DEST),str(ARENA/'build/sea_inland/classes'),args[args.index('-cp')+1]])
    ticks=verify(name)['ticks']
    with (context/'check.log').open('wb')as stream:
        subprocess.run(args+['--verify-replay',output.name,str(ticks)],cwd=context,stdout=stream,stderr=subprocess.STDOUT,check=True)
    log=(context/'check.log').read_text('utf8',errors='replace')
    if "checksums don't match" in log or "RWAI_REPLAY_OK" not in log or 'Replay: Unit cap: 1000' not in log:
        raise ValueError('Replay disagreement')
    hashes={str(t):sha(context/f'private-{t*60}.txt')for t in COURSE[name]}
    arena.write(context/'receipt.json',dict(frames=hashes,commands=sha(output)))
    print(name,len(hashes),'valid')


if __name__=='__main__':
    DEST.mkdir(exist_ok=False)
    v=(b.HOME/'core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayEngine.java').read_text('utf8')
    m='        if (this.isStopped || !this.P || !this.isReplaying) {\n            return;\n        }'
    if v.count(m)!=1:raise ValueError('No observer hook')
    f=DEST/'ReplayEngine.java'
    f.write_text(v.replace(m,m+HOOK),'utf8')
    java,lib=arena.paths()
    subprocess.run([java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',str(lib/'*'),'-d',DEST,f],check=True)
    with ThreadPoolExecutor(2) as pool:list(pool.map(run,NAMES))
