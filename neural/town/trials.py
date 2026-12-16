"""Local base maps for all four matched seats on the two maps the user supplied."""
from pathlib import Path
import os,shutil,subprocess,re
from concurrent.futures import ThreadPoolExecutor
from .human import LOCAL
from ..fieldstats import load_batch,arena,ARENA,sha
from .gate import PROTOCOL


def sample(record):
    n,r=record
    old=arena.job(ARENA/n,r['index'])
    if n=='town_staged_late' and r['map']==32:out=LOCAL/'lava-final'
    elif n.startswith('town_staged'):out=LOCAL/(n+'-'+str(r['index']))
    else:out=LOCAL/(('trace-' if n=='town_ward' else 'late-')+str(r['index']))
    (out/'replays').mkdir(exist_ok=True,parents=True)
    file=out/'replays/match.replay'
    source=old/'replays/match.replay'
    if not file.exists():shutil.copyfile(source,file)
    if not r['verified'] or sha(file)!=r['replay'] or r['seat']!=1:raise ValueError('trace source')
    shutil.copyfile(old/'check-room/preferences.toml',out/'preferences.toml')
    args=arena.launch_arguments(out,income=2.5)
    args[1:1]=['-XX:ActiveProcessorCount=2','-XX:+UseSerialGC','-Drwai.auditBuildings=true']
    build='town_room5' if n.startswith('town_staged') else 'town_room4'
    args[args.index('-cp')+1]=str(ARENA/'build'/build/'classes')+os.pathsep+args[args.index('-cp')+1]
    if not (out/'native.log').exists():
        with (out/'native.log').open('wb') as fp:
            subprocess.run(args+['--trace-replay',file.name,str(r['ticks'])],cwd=out,stdout=fp,stderr=subprocess.STDOUT,check=True)
    txt=(out/'native.log').read_text('utf8',errors='replace')
    if "checksums don't match" in txt or 'RWAI_REPLAY_OK' not in txt or 'end of replay block found' not in txt:
        raise ValueError('trace mismatch')
    title={1:'Big Island',23:'Shore to Shore',27:'Huge Subdivide',32:'Lava Bio-grid'}[r['map']]
    path=out/'replay-trace.json'
    if n in ('town_final_late','town_staged_late'):
        version='0.2.0' if r['arm']==arena.read(PROTOCOL)['control'] else '0.2.1' if n=='town_staged_late' else '首轮候选'
        return dict(file=path.relative_to(LOCAL).as_posix(),sha=sha(path),side=r['side'],map=r['map'],result=r['outcome'],
                    caption=f'{title} · {version} 对 0.1.11',labels=['0.1.11',version])
    version='0.2.1' if n=='town_staged_maps' else '首轮候选'
    return dict(file=path.relative_to(LOCAL).as_posix(),sha=sha(path),side=r['side'],map=r['map'],result=r['outcome'],
                caption=f'{title} · {version} · 位置 {r["side"]+1}',labels=['0.2.0',version])


if __name__=='__main__':
    m=arena.read(PROTOCOL)
    p,r=load_batch('town_ward')
    chosen=[q for q in r if q['map'] in (1,23) and q['arm']==m['candidate']]
    assert len(chosen)==4 and m['engine']==p['engine']
    entries=[('town_ward',v)for v in chosen]
    if (ARENA/'town_staged_maps/report.json').exists():
        rev=arena.read(ARENA/'town_follow.json')
        plan,items=load_batch('town_staged_maps')
        if plan['engine']!=rev['engine']:raise ValueError('wrong deployment')
        entries=[('town_staged_maps',v)for v in items if v['arm']==rev['revised']]+entries
    if (ARENA/'town_final_late/report.json').is_file():
        plan,longs=load_batch('town_final_late')
        if plan['engine']!=m['engine']:raise ValueError('wrong build')
        entries+=[('town_final_late',q)for q in longs if q['map']==27 and q['side']==1]
    if (ARENA/'town_staged_late/report.json').exists():
        plan,more=load_batch('town_staged_late')
        if plan['engine']!=arena.read(ARENA/'town_follow.json')['engine']:raise ValueError('wrong long game version')
        entries+=[('town_staged_late',q)for q in more if q['map']==32 and q['side']==1 and q['arm']!=m['control']]
        entries+=[('town_staged_late',q)for q in more if q['map']==27 and q['side']==1 and q['arm']!=m['control']]
    with ThreadPoolExecutor(2)as ex:items=list(ex.map(sample,entries))
    arena.write(LOCAL/'trials.json',items)
    print('Complete',len(items))
