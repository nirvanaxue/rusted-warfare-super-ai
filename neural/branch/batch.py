"""Issue randomized, masked branches plus two identical no-intervention controls."""
from __future__ import annotations
from collections import Counter
from .fork import *
import argparse

def plan(source,maximum=0):
    folder=ROOT/source
    jobs=arena.read(folder/'plan.json')['rooms']
    rooms=[]
    for i,j in enumerate(jobs):
        name=f'room{i:03d}'
        d=arena.read(folder/name/'done.json')
        assert d['job']==j and (d.get('verified') or d.get('synthetic') and j.get('synthetic'))
        cases=[]
        rng=random.Random(225017+i+1000*j['map'])
        for vals,ref in d['points'].values():
            if vals[-1]:continue
            actions=list(range(1,7));rng.shuffle(actions)
            cases.append([vals[0],0,*actions,0])
        rng.shuffle(cases)
        if maximum:cases=cases[:maximum]
        fam=j['layout']['family'] if j['layout'] else j['map']
        key='test' if source=='reserve' else 'valid' if fam in [3,22,5,21301,21305,21308] else 'train'
        if j.get('synthetic'):
            key='drill' if j.get('validation') else 'train'
            fam=42000+i//2+1000*int(j.get('validation',False))
        rooms.append(dict(id=name,scenarios=cases,group=key,family=fam,hash=sha(folder/name/'done.json')))
    return rooms
def execute(source,version,label,workers,maximum=0,limit=1800,first=None):
    root=ROOT/label
    base=ROOT/source
    jobs=plan(source,maximum)
    if first:jobs=jobs[:first]
    stage=ROOT/('sim'+version)
    code=arena.read(stage/'build.json')
    if b.fingerprint(stage/'classes')!=code['classes']:raise ValueError('fork code changed')
    put(root/'plan.json',dict(source=source,sampler=sha(base/'plan.json'),version=version,code=code,rooms=jobs,limit=limit))
    counts=Counter()
    start=time.monotonic()
    with ThreadPoolExecutor(max_workers=workers)as pool:
        tasks=[pool.submit(room,root/j['id'],base/j['id'],version,j['scenarios'],limit)for j in jobs if j['scenarios']]
        for num,t in enumerate(as_completed(tasks),1):
            out=t.result()
            counts.update(out['counts'])
            st=dict(done=num,total=len(tasks),elapsed=round(time.monotonic()-start,2),**counts)
            print(st,flush=True);arena.write(root/'status.json',st)
    if b.fingerprint(stage/'classes')!=code['classes']:raise ValueError('fork code changed')
    put(root/'done.json',dict(total=len(tasks),results={j['id']:sha(root/j['id']/'fork.tsv')for j in jobs if j['scenarios']},**counts))
if __name__=='__main__':
    p=argparse.ArgumentParser()
    for key in ['source','version','label']:p.add_argument(key)
    p.add_argument('workers',type=int);p.add_argument('--maximum',type=int,default=0)
    p.add_argument('--first',type=int);p.add_argument('--limit',type=int,default=1800)
    execute(**vars(p.parse_args()))
