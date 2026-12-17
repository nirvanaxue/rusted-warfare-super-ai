"""Re-read the two emulator recordings under neutral names, using the generated Android reader in a desktop JVM."""
from __future__ import annotations
import os,re,shutil,subprocess
from .schedule import LOCAL,ARENA,b,arena,sha,RELEASE21
from ..field import RELEASE20
import replay_orders as ro

DIR=b.ROOT/'.local/ct022-release'
SOURCE=DIR/'rwx/core/src/main/java/com/corrodinggames/rts/gameFramework'
ROOT=LOCAL/'check-022'
def reader(label='single',*,release=None,selected=None):
    DIR=b.ROOT/'.local'/('ct'+(release or '022')+'-release')
    ROOT=LOCAL/('check-'+(release or '022'))
    SOURCE=DIR/'rwx/core/src/main/java/com/corrodinggames/rts/gameFramework'
    ROOT.mkdir(exist_ok=True)
    java,lib=arena.paths()
    subprocess.run([java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',str(lib/'*'),'-d',ROOT,
                    SOURCE/'ReplayEngine.java',SOURCE/'ReplayWriter.java'],check=True)
    results={}
    client=LOCAL/('client-escort-'+label)
    verification='verified.json' if release else 'validated.json'
    if arena.read(client/'policy.json')['engine']!=arena.read(DIR/verification)['policy']['engine']:
        raise ValueError('mismatched Android classes')
    if not (client/'classes/com/corrodinggames/rts/game/ai/strategy/AiRegistry.class').is_file():
        raise ValueError('Android registry unavailable')
    roles=('fair','plus') if release else ('fair','plus','pre-menu/fair','pre-menu/plus')
    for role in (selected or roles):
        original=DIR/(role+'.replay')
        with original.open('rb')as f:
            if ro.utf(f)!='rustedWarfareReplay':raise ValueError('not a replay')
            engine,protocol=ro.fields(f,'ii')
            version=ro.utf(f);ro.value(f,'?')
            n,seed=ro.block(f)
            data,flag,cap=ro.fields(seed,'iii')
            if n!='seed' or flag!=0x43544350 or cap!=1000:raise ValueError('unit cap')
        record=ro.inspect(original)
        loc=ROOT/role
        (loc/'replays').mkdir(exist_ok=True,parents=True)
        copy=loc/'replays'/'renamed.replay'
        shutil.copyfile(original,copy)
        if sha(copy)!=sha(original):raise ValueError('reader input')
        shutil.copyfile(LOCAL/'big/check/preferences.toml',loc/'preferences.toml')
        args=arena.launch_arguments(loc,income=2.5)
        args[1:1]=['-XX:ActiveProcessorCount=2','-XX:+UseSerialGC']
        # ReplayEngine alone is insufficient. On desktop the Android AI difficulty IDs
        # would otherwise go through the engine's legacy income fallback.
        idx=args.index('-cp')+1
        args[idx]=os.pathsep.join([str(ROOT),str(client/'classes'),str(DIR/'rwx/core/src/main/resources'),args[idx]])
        ticks=record['native_metadata']['ticks']
        with (loc/'test.log').open('wb')as file:
            rc=subprocess.run(args+['--verify-replay',copy.name,str(ticks)],cwd=loc,stdout=file,stderr=subprocess.STDOUT).returncode
        s=(loc/'test.log').read_text('utf8',errors='replace')
        if rc or 'RWAI_REPLAY_OK' not in s or 'Replay: Unit cap: 1000' not in s:
            raise ValueError('readback failed')
        hits=s.count("checksums are matching")
        misses=s.count("checksums don't match")
        if hits+misses<1:raise ValueError('no intermediate checks')
        first=re.search(r"checksums don't match!!\s*[^\n]*game frameNumber:(\d+)",s)
        results[role]=dict(protocol=protocol,ticks=ticks,commands=len(record['commands']),matches=hits,diffs=misses,
                 first_difference=int(first[1]) if first else None,renamed_cap=cap,identical=misses==0)
        print(role,results[role])
    arena.write(DIR/'reader.json',results)
    if any(q['diffs'] for q in results.values()):print('REPLAY MISMATCH: review per-file counts in reader.json')

def device():
    result=arena.read(DIR/'validated.json')
    m=arena.read(b.ROOT/'android/models/manifest.json')
    if result['policy']!=m or result['version']!='0.2.2' or result['android_sha256']!=sha(DIR/'RW1.15-CrimsonTide-v0.2.2.apk'):
        raise ValueError('wrong signed build')
    prior=arena.read(b.ROOT/'reports/tide-v021.json')
    if result['certificate_sha256']!=prior['certificate_sha256'] or result['package']!=prior['package']:raise ValueError('upgrade signature')
    upgrade=(DIR/'upgrade.txt').read_text('utf-8-sig')
    if re.findall('versionCode=(\\d+)',upgrade)!=['20101','20201']:raise ValueError('wrong installed versions')
    modes={}
    text=(DIR/'latest-check.txt').read_text('utf-8-sig')
    if 'CT3_FALLBACK' in text or 'FATAL EXCEPTION' in text:raise ValueError('inspect mobile log')
    arm=None;mode=None
    for line in text.splitlines():
        if 'FIELD_START 1 ' in line:
            arm=line.split('FIELD_START 1 ')[1].strip()
            mode=None
        if 'TIDE_RULES team=1 ' in line:
            mode=None
            q=re.search(r'code=(\d+) upgraded=true rate=([0-9.]+)',line)
            if q and arm:
                code=int(q[1])
                want=m['arm']
                rate=float(q[2])
                if arm!=want+' true' or rate!=(1.0 if code%2 else 1.5):raise ValueError(('mode',code))
                mode=code
                modes.setdefault(code,dict(code=code,arm=want,income=rate,decided=False))
            arm=None
        if mode and 'CT3_DECISION 1 ' in line:modes[mode]['decided']=True
    print('checked',[(q,v['decided'])for q,v in modes.items()])
    if set(modes)!={95,96} or not all(v['decided']for v in modes.values()):raise ValueError('missing mode')
    menu=(DIR/'rwx/core/src/main/kotlin/io/github/rwx/ui/model/MainMenuViewModel.kt').read_text('utf8')
    catalog=(DIR/'rwx/core/src/main/java/com/corrodinggames/rts/game/ai/custom/CustomAiCatalog.java').read_text('utf8')
    if menu.count('赤潮 · ')!=2 or '基地规划' in menu or '经典 0.' in menu or catalog.count('TrainingStrategy.')!=2:
        raise ValueError('more than the requested modes')
    arena.write(DIR/'modes.json',list(modes.values()))

if __name__=='__main__':
    reader();device()
    if not all(v['identical']for v in arena.read(DIR/'reader.json').values()):raise ValueError('recorded mismatch in replay check')
