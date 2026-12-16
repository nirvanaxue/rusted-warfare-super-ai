"""Headless-only replay write barrier. Preserve the native stream format and its original counters."""
from pathlib import Path
import os
import re
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch
from .league import ROOT, arena, b, command_hash, sha
from .teachers import generate
from .causal import prefix

SOURCE=b.HOME/'core/src/main/java/com/corrodinggames/rts/gameFramework/ReplayWriter.java'


def add_writer(src):
    text=SOURCE.read_text('utf-8')
    swaps=[
        ('if (this.stopped) {','if (!this.running || this.stopped) {'),
        ('skipped due to stopped recording");','skipped due to stopped recording");\n            return;'),
        ('        this.running = false;\n',''),
        ('        this.lastFlushTime = 0L;', '        this.lastFlushTime = 0L;\n        this.running = false;'),
        ('if (this.running) {\n                wait();','while (this.running && this.commandQueue.isEmpty()) {\n                wait();'),
        ('while (this.running) {','while (this.running || !this.commandQueue.isEmpty()) {'),
        ('if (this.commandQueue.size() > 0)', 'if (!this.commandQueue.isEmpty())'),
        ('if (this.commandQueue.size() == 0)', 'if (this.commandQueue.isEmpty())'),
    ]
    for a,z in swaps:
        if text.count(a)!=1:raise ValueError(a)
        text=text.replace(a,z)
    (src/'ReplayWriter.java').write_text(text,encoding='utf8',newline='\n')


def regression(name):
    root=ROOT/name
    root.mkdir(exist_ok=False)
    src=generate(root)
    add_writer(src)
    with patch.object(b,'SRC',src):
        classes=b.compile_sources(root,False)
    pairs=[('teachB',33),('teachB',71),('dev_m0',1),('dev_r1',16),('cycle1',30),
           ('teacher1',73),('roll1',15),('roll1',165)]
    pairs+=[('b0dev',i) for i in (0,1,6,7,8,9,12,13)]
    native=arena.launch_arguments
    def launch(d,**kwargs):
        name,j=pairs[int(d.name.split('-')[-1])]
        past=ROOT/name
        p=arena.read(past/'plan.json')
        job=p['jobs'][j]
        cfg=p['config']
        s=job['side']
        opts=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',f'-Dct3.mode.{s}='+cfg['mode'],
              f'-Dct3.rival.{s}={1-s}',f'-Dct3.weights.{s}={past/"actor.bin"}',
              f"-Dct3.seed={job['match']['seed']*997+job['map']}",f"-Dct3.seconds={cfg['seconds']}"]
        if cfg.get('budget'):
            opts.extend([f"-Dbudget.mode.{s}={cfg['budget']}",f'-Dbudget.net.{s}={past/"actor.bin"}'])
        if job['opponent']=='frozen':
            opts.extend([f'-Dct3.mode.{1-s}=greedy',f'-Dct3.weights.{1-s}={past/"opponent.bin"}',
                         f'-Dct3.rival.{1-s}={s}'])
        if job['opponent'] in ('history','early'):
            opp='opponent' if job['opponent']=='history' else 'early'
            opts.extend([f'-Dbudget.mode.{1-s}=greedy',f'-Dbudget.net.{1-s}={past/(opp+".bin")}',
                         f'-Dct3.rival.{1-s}={s}'])
        cmd=native(d,**kwargs)
        i=cmd.index('-cp')+1
        cmd[i]=str(classes)+os.pathsep+cmd[i]
        return cmd[:1]+opts+cmd[1:]
    def check(i):
        n,j=pairs[i]
        old=arena.job(ROOT/n,j)
        d=arena.job(root,i)
        ref=arena.read(old/'result.json')
        spec=arena.read(old/'match.json')
        r=arena.run_match(spec,d)
        path=d/r['replay']
        commands,h=command_hash(path)
        log=(d/'engine.log').read_text('utf8',errors='replace')
        same=all(ref.get(key)==r.get(key) for key in ('ticks','outcome','winner','end_units','end_credits','peak_units'))
        before=prefix(old/ref['replay'],r['ticks']-50)==prefix(path,r['ticks']-50)
        ok=arena.verify_replay(d,r)
        remaining=re.findall(r'Remainding commands: (\d+)',log)
        return dict(source=n,index=j,same_end=same,prefix=before,native=ok,remaining=remaining,commands=commands,
                    control=h==command_hash(old/ref['replay'])[1] if n=='b0dev' else None)
    with patch.object(arena,'launch_arguments',launch),ThreadPoolExecutor(6) as pool:
        rows=list(pool.map(check,range(len(pairs))))
    arena.write(root/'report.json',dict(source=sha(SOURCE),engine=b.fingerprint(classes),rows=rows))
    print('native, unchanged end, unchanged prefix, drained, same clean controls',
          sum(r['native'] for r in rows),sum(r['same_end'] for r in rows),sum(r['prefix'] for r in rows),
          sum(r['remaining']==['0'] for r in rows),sum(r['control'] is True for r in rows))


if __name__=='__main__':
    import sys
    regression(sys.argv[1])
