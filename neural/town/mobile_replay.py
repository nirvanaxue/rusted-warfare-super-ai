"""Use the generated Android replay reader on the original files, with default hosted preferences."""
from .human import LOCAL,NAMES
from ..field import b,arena,sha
from pathlib import Path
import os,shutil,subprocess
import replay_orders as ro

def test():
    code=b.ROOT/'.local/ct021-release/rwx/core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayEngine.java'
    java,lib=arena.paths()
    root=LOCAL/('reader-'+sha(code)[:14])
    root.mkdir(exist_ok=True)
    subprocess.run([java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',str(lib/'*'),'-d',root,code,code.with_name('ReplayWriter.java')],check=True)
    for name in reversed(NAMES):
        orig=LOCAL/name
        path=root/name
        (path/'replays').mkdir(exist_ok=True,parents=True)
        file=path/'replays'/('CT_III_100_'+name+'.replay')
        shutil.copyfile(orig/'replays/match.replay',file)
        assert sha(file)==sha(orig/'replays/match.replay')
        shutil.copyfile(orig/'check/preferences.toml',path/'preferences.toml')
        assert 'teamUnitCapHostedGame = "250"' in (path/'preferences.toml').read_text('utf8')
        args=arena.launch_arguments(path,income=2.5)
        args[1:1]=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC']
        args[args.index('-cp')+1]=str(root)+os.pathsep+args[args.index('-cp')+1]
        ticks=ro.play_local.replay_metadata(file)['ticks']
        with (path/'native.log').open('wb')as out:
            rc=subprocess.run(args+['--verify-replay',file.name,str(ticks)],cwd=path,stdout=out,stderr=subprocess.STDOUT).returncode
        text=(path/'native.log').read_text('utf8',errors='replace')
        result=dict(code=rc,reader=sha(code),tick=ticks,mismatched=text.count("checksums don't match"),
                    matched=text.count("checksums are matching"),complete='RWAI_REPLAY_OK' in text,
                    cap=1000 if 'Replay: Unit cap: 1000' in text else -1)
        print(name,result,flush=True)
        arena.write(path/'test.json',result)
        if rc or not result['complete'] or result['mismatched'] or result['cap']!=1000:raise ValueError(name)


if __name__=='__main__':test()
