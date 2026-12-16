"""Test-only hidden state intervention. Never mix the instrumented engine with rollouts."""
from pathlib import Path
import os
import subprocess
import json
import re
from unittest.mock import patch
import argparse
import arena
import tide_benchmark as b
from .league import ROOT, command_hash, sha

HOOK='''public void onEconomy(AiContext context, float elapsedFrames) {'''
EXTRA='''
        if (context.team().teamId == 1 && Boolean.getBoolean("test.freezeOpponent")) return;
        if (context.team().teamId == 0 && !context.visibleEnemies().isEmpty())
            System.out.println("TEST_CONTACT "+context.tick());
'''


def run(name,actor,budget=False):
    root=ROOT/name
    root.mkdir(exist_ok=False)
    if budget:
        from .teachers import generate
        with patch.object(b,'SRC',generate(root)):
            classes=b.compile_sources(root,False)
    else:
        classes=b.compile_sources(root,False)
    src=root/'sources/TrainingStrategy.java'
    text=src.read_text(encoding='utf8')
    if text.count(HOOK)!=1:
        raise ValueError('Economy hook changed')
    src.write_text(text.replace(HOOK,HOOK+EXTRA),encoding='utf8')
    java,lib=arena.paths()
    subprocess.run([java.with_name('javac.exe'),'-encoding','UTF-8','-proc:none',
        '-cp',str(classes)+os.pathsep+str(lib/'*'),'-d',classes,src],check=True)
    w=(ROOT/actor/'actor.bin').resolve()
    native=arena.launch_arguments

    def launch(d,**kw):
        cmd=native(d,**kw)
        i=cmd.index('-cp')+1
        cmd[i]=str(classes)+os.pathsep+cmd[i]
        args=['-Dct3.mode.0=greedy',f'-Dct3.weights.0={w}','-Dct3.rival.0=1',
              '-Dct3.seconds=120','-XX:ActiveProcessorCount=2','-XX:+UseSerialGC',
              '-Dtest.freezeOpponent='+str(d.name.endswith('idle')).lower()]
        if budget:
            args[0]='-Dct3.mode.0=shadow'
            args.extend(['-Dbudget.mode.0=greedy',f'-Dbudget.net.0={w}'])
        return cmd[:1]+args+cmd[1:]

    rows=[]
    with patch.object(arena,'launch_arguments',launch):
        for idx in [3,12,20,23]:
            spec=arena.spec('maps/skirmish/'+b.MAPS[idx],'crimson-ii','crimson-ii',31415,120,income=2.5)
            pair=[]
            hashes=[]
            for variant in ['active','idle']:
                d=root/f'{idx}-{variant}'
                r=arena.run_match(spec,d)
                if r['status']!='valid' or r['starting_visible_enemies'][0] or not arena.verify_replay(d,r):
                    raise ValueError(d)
                txt=(d/'engine.log').read_text('utf8',errors='replace')
                expected='BUDGET_START 0 greedy true' if budget else 'CT3_START 0 greedy public'
                if 'CT3_FALLBACK' in txt or expected not in txt:
                    raise ValueError('Model not loaded')
                contact=re.search(r'TEST_CONTACT (\d+)',txt)
                events=[json.loads(line[4:]) for line in txt.splitlines() if line.startswith('CT3 [')]
                if budget:
                    events=[json.loads(line[6:]) for line in txt.splitlines() if line.startswith('BSTEP [')]
                orders=[int(t) for t in re.findall(r'CRIMSON_DISPATCH team=1 tick=(\d+)',txt)]
                pair.append((int(contact[1]) if contact else r['ticks']+1,events,orders))
                hashes.append(command_hash(d/r['replay'])[1])
            stop=min(item[0] for item in pair)
            def before(item):
                if budget:
                    return [(e[1:3]+e[5:10], [k for k,x in enumerate(e[3]) if x]) for e in item[1] if e[1]<stop]
                return [(e[1:6],[a[1:] for a in e[7]]) for e in item[1] if e[1]<stop]
            a,z=map(before,pair)
            active=[t for t in pair[0][2] if t<stop]
            if not active or pair[1][2] or hashes[0]==hashes[1]:
                raise ValueError('No hidden intervention')
            rows.append(dict(map=idx,until_tick=stop,hidden_dispatches=len(active),
                             events=len(a),free_choices=sum(len(x[1])>1 for x in a[1:]),
                             same=a==z,commands=hashes))
            print(rows[-1],flush=True)
    arena.write(root/'report.json',dict(rows=rows,model=sha(w),engine=b.fingerprint(classes)))
    if not all(r['same'] for r in rows) or sum(r['free_choices'] for r in rows)<1:
        raise ValueError('Investigate divergent or empty prefixes')


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('model')
    p.add_argument('--budget',action='store_true')
    a=p.parse_args()
    run(a.name,a.model,a.budget)
