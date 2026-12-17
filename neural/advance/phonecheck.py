"""Desktop comparison of generated Android Java with the frozen decision code. Not an ARM test."""
from __future__ import annotations
import os,subprocess,sys,shutil
from pathlib import Path
from unittest.mock import patch
import argparse
from ..town.human import LOCAL
from ..field import arena,b,ARENA,sha,verified,command_hash

SOURCE=b.ROOT/'.local/ct025-release/rwx/core/src/main'
DEST=LOCAL/'client-escort'


def prepare():
    dest=DEST/'classes'
    dest.mkdir(parents=True,exist_ok=True)
    java,lib=arena.paths()
    root=SOURCE/'java/com/corrodinggames/rts/game/ai'
    sources=list((root/'custom/training').glob('*.java'))+[root/'strategy/AiOrders.java',root/'strategy/AiRegistry.java',root/'custom/CustomAiCatalog.java']
    if any(x.name in ('RecordedStyle.java','RoleFixture.java','Review.java') for x in sources):raise ValueError('Training fixture leak')
    with (DEST/'compile.log').open('wb') as out:
        cmd=[java.with_name('javac.exe'),'-proc:none','-encoding','UTF-8','-cp',str(lib/'*'),'-d',dest,*sources]
        if subprocess.run(cmd,stdout=out,stderr=subprocess.STDOUT).returncode:raise ValueError('Failed to compile decision code')
    frozen=arena.read(b.ROOT/'android/models/manifest.json')
    files=dict(arena.read(ARENA/'town_follow.json')['files'],clash='clash3/clash.bin')
    if 'moves' in frozen:files['moves']=frozen['moves']+'/moves.bin'
    model=dict(frozen,candidate=frozen['arm'],files=files)
    if b.fingerprint(ARENA/'build'/model['build']/'classes')!=model['engine']:raise ValueError('engine mismatch')
    for k,v in model['models'].items():
        p=SOURCE/'resources/ct3'/(k+'.bin')
        if sha(p)!=v or sha(ARENA/'weights'/files[k])!=v:raise ValueError('Unexpected weights')
    return model


def simulate(m,idx,apk,seconds):
    folder=DEST/f"{idx}-{'mobile' if apk else 'bench'}"
    spec=arena.spec('maps/skirmish/'+b.MAPS[idx],'crimson-ii','crimson-ii',53617,seconds,income=2.5,wall_seconds=900)
    original=arena.launch_arguments
    def arguments(loc,**kw):
        args=original(loc,**kw)
        classes=DEST/'classes' if apk else ARENA/'build'/m['build']/'classes'
        k=args.index('-cp')+1
        args[k]=os.pathsep.join([str(classes),str(SOURCE/'resources'),args[k]])
        properties=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC']
        if not apk:
            properties+=['-Dfield.clock=900','-Dct3.seconds=3600']
            properties+=[f'-Dfield.net.{key}={ARENA/"weights"/filename}' for key,filename in m['files'].items()]
            for side in [0,1]:
                properties += [f'-Dfield.mode.{side}={m["candidate"]}',f'-Dct3.rival.{side}={1-side}']
        return args[:1]+properties+args[1:]
    with patch.object(arena,'launch_arguments',arguments):
        if not (folder/'result.json').exists():r=arena.run_match(spec,folder)
        else:
            if arena.read(folder/'match.json')!=spec:raise ValueError('Different room')
            r=arena.read(folder/'result.json')
        if r['status']!='valid':raise ValueError(folder)
        if not verified(folder,r,arguments):raise ValueError('Failed replay validation')
    txt=(folder/'engine.log').read_text('utf8',errors='ignore')
    if 'CT3_FALLBACK' in txt or any(f"FIELD_START {i} {m['candidate']} true" not in txt for i in [0,1]):
        raise ValueError('Missing policy')
    amount,digest=command_hash(folder/r['replay'])
    return dict(map=idx,result=r['outcome'],ticks=r['ticks'],commands=amount,sha=digest,
                plot=txt.count('CT3_PLOT_ACTIVE'),applied=txt.count('CT3_FIRST_PLOT'),init=txt.count('CT3_MODELS_OK'),contact=txt.count('CT3_CONTACT'),predictions=txt.count('X_PROB '),arcs=txt.count('X_ARC '))


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('label')
    p.add_argument('--maps',default='1,23,4')
    p.add_argument('--seconds',default=1800,type=int)
    args=p.parse_args()
    if not args.label.isalnum():raise ValueError('label')
    DEST=LOCAL/('client-escort-'+args.label)
    m=prepare();report=[]
    recipe=DEST/'policy.json'
    if recipe.is_file() and arena.read(recipe)!=m:raise ValueError('choose a unique trial directory')
    arena.write(recipe,m)
    for idx in map(int,args.maps.split(',')):
        a=simulate(m,idx,False,args.seconds)
        b1=simulate(m,idx,True,args.seconds)
        equal=a['sha']==b1['sha'] and a['ticks']==b1['ticks']
        print(idx,equal,a,b1,flush=True)
        report.append(dict(map=idx,equal=equal,trained=a,mobile=b1))
    arena.write(DEST/'report.json',report)
    if not all(r['equal'] for r in report):raise ValueError('Decision divergence in mobile port')
