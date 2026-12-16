"""Read two explicitly supplied records. Export only aggregate observations, never the original games."""
from __future__ import annotations
from pathlib import Path
from collections import Counter
import argparse
import os
from math import dist,hypot
import re
import shutil
import statistics as st
import subprocess
from ..field import ARENA,arena,sha
import replay_orders as ro

LOCAL=ARENA.parent/'private_town'
NAMES=('shore','big')
LABELS=('Shore to Shore','Big Island')
ROLES='generator air land lab air_post ground_post support'.split()


def kind(s):
    if 'fabricator' in s:return 0
    if s=='airFactory':return 1
    if s=='landFactory' or s.startswith('mechFactory'):return 2
    if s=='experimentalLandFactory':return 3
    if 'antiAirTurret' in s:return 4
    if 'turret' in s.lower():return 5
    if s in ('laserDefence','repairbay'):return 6
    return -1


def xy(u):return u['x'],u['y']


def center(q):return q['base_x'],q['base_y']


def ready(q):
    return [x for x in q['structures'] if x['progress']>=1]


def snapshot(name):
    return arena.read(LOCAL/name/'solo/replay-trace.json')


def actions(name):return arena.read(LOCAL/name/'actions.json')['commands']


def import_replay(name,source):
    d=LOCAL/name
    target=d/'replays/match.replay'
    target.parent.mkdir(parents=True,exist_ok=True)
    if not target.exists():shutil.copyfile(source,target)
    if sha(target)!=sha(source):raise ValueError('Do not replace a previous recording')
    data=ro.inspect(target)
    arena.write(d/'actions.json',data)
    for mode in ['check','solo']:
        out=d/mode
        (out/'replays').mkdir(exist_ok=True,parents=True)
        path=out/'replays/match.replay'
        if not path.exists():shutil.copyfile(target,path)
        if sha(path)!=sha(target):raise ValueError('Reproduction mismatch')
        if (out/'native.log').exists():continue
        if mode=='solo':
            pref=(d/'check/preferences.toml').read_text('utf8')
            (out/'preferences.toml').write_text(pref.replace('teamUnitCapHostedGame = "250"','teamUnitCapHostedGame = "1000"'),'utf8')
        args=arena.launch_arguments(out,income=2.5)
        args[1:1]=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC','-Drwai.auditBuildings=true']
        args[args.index('-cp')+1]=str(ARENA/'build/sea_inland/classes')+os.pathsep+args[args.index('-cp')+1]
        args[args.index('-Xmx768m')]='-Xmx2400m'
        with (out/'native.log').open('wb')as f:
            subprocess.run(args+['--trace-replay','match.replay',str(data['native_metadata']['ticks'])],stdout=f,
                           stderr=subprocess.STDOUT,cwd=out,check=True)


def verify(name):
    root=LOCAL/name
    original=root/'replays/match.replay'
    data=ro.inspect(original)
    if data!=arena.read(root/'actions.json'):raise ValueError('Parsed actions changed')
    meta=data['native_metadata']
    if meta['resyncs'] or len(data['commands'])!=meta['commands']:raise ValueError('Timeline discontinuity')
    audits=[]
    for mode,cap in [('check',250),('solo',1000)]:
        d=root/mode
        if sha(original)!=sha(d/'replays/match.replay'):raise ValueError('Replay changed')
        log=(d/'native.log').read_text('utf8',errors='replace')
        ok=log.count('checksums are matching')
        bad=log.count("checksums don't match")
        end=re.search(r'RWAI_REPLAY_OK tick=(\d+)',log)
        if (not end or abs(int(end[1])-meta['ticks'])>2 or 'end of replay block found' not in log
            or f'Replay: Unit cap: {cap}' not in log or 'incomeMultiplier: 2.5' not in log or not ok):
            raise ValueError('Unverified playback')
        if mode=='solo' and bad:raise ValueError('Failed checksums')
        audits.append(dict(cap=cap,agree=ok,mismatch=bad))
    return dict(ticks=meta['ticks'],commands=meta['commands'],protocol=data['protocol'],room=2.5,audits=audits)


def team_story(timeline,orders,side):
    series=[q['teams'][side]for q in timeline]
    home=center(series[0]);target=center(timeline[0]['teams'][1-side]);span=dist(home,target)
    def front(q):
        return sum((x-a)*(b-a)/span for x,a,b in zip(q,home,target))
    def group(xs,roles):return [u for u in xs if kind(u['type']) in roles]
    def take(z):return Counter(u['type']for u in z['army_trace'])
    def summary(item):
        units=ready(item)
        return dict(army=len(item['army_trace']),mix=dict(take(item).most_common(6)),credits=int(item['credits']),
                    home=sum(dist(home,xy(u))<800 for u in group(units,[4,5,6])),
                    posts=len(group(units,[4,5,6])),aa=len(group(units,[4])),
                    aa3=sum(u['type']=='c_antiAirTurretT3' for u in units),
                    fabs=len(group(units,[0])),shops=len(group(units,[1,2,3])),mines=len(item['resource_sites']))
    records=[r for r in orders if r['team']==side]
    top=max(series,key=lambda r:len(r['army_trace']))
    peak={}
    for i,title in enumerate(ROLES):
        best=max((group(ready(state),[i])for state in series),key=len)
        pts=list(map(xy,best))
        if not pts:continue
        peak[title]=dict(count=len(pts),front_median=round(st.median(map(front,pts))),beyond500=sum(front(x)>500 for x in pts),
              radial_max=round(max(dist(home,q) for q in pts)),
              neighbor_median=round(st.median(min(dist(q,e) for e in pts if q!=e) for q in pts)) if len(set(pts))>1 else None)
    air_orders=[tuple(r['waypoint'])for r in records if kind(r.get('build_type',''))==4]
    repeat=Counter(air_orders)
    moves=similar=0;prev={}
    for r in records:
        if r.get('order')!='move':continue
        for uid in r['unit_ids']:
            old=prev.get(uid)
            if old is not None and r['tick']-old['tick']<=150 and dist(old['waypoint'],r['waypoint'])<=125:similar+=1
            prev[uid]=r;moves+=1
    return dict(commands=len(records),largest_order=max(len(x['unit_ids']) for x in records),
                repeated_near_moves=similar,move_recipients=moves,
                ground_factories=max(len(group(ready(x),[2]))for x in series),
                anti_air_orders=len(air_orders),aa_order_sites=len(repeat),max_aa_repeats=max(repeat.values(),default=0),
                aa_observed=len({u['id']for x in series for u in x['structures']if kind(u['type'])==4}),
                peak_army=summary(top),peak_posts=max(len(group(ready(x),[4,5,6]))for x in series),layout=peak,
                by_minute={str(int(t['tick']/3600)):summary(s) for t,s in zip(timeline,series)if t['tick']%3600==0},
                end=summary(series[-1]))


def analyze():
    evidence={}
    for name,label in zip(NAMES,LABELS):
        receipt=verify(name)
        v=snapshot(name)
        if any([q['side'] for q in z['teams']]!=[0,1] for z in v):raise ValueError('unexpected seats')
        if any(x['tick']!=600*i for i,x in enumerate(v[:-1])):raise ValueError('sample gap')
        a=actions(name)
        receipt.update(initial=[z['credits']for z in v[0]['teams']],samples=len(v),sides=[team_story(v,a,i) for i in range(2)])
        evidence[label]=receipt
        print(label,receipt['audits'],[e['peak_army']['army'] for e in receipt['sides']])
    arena.write(ARENA/'town_observations.json',evidence)


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--files',nargs=2,type=Path,metavar=('SHORE','ISLAND'))
    a=parser.parse_args()
    if a.files:
        for n,f in zip(NAMES,a.files):import_replay(n,f)
    analyze()
