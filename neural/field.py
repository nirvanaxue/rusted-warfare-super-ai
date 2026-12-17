"""P1+ workbench. A game gets an isolated JVM, fresh policy memory and one complete recording."""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor,as_completed
import gzip
import json
import os
from pathlib import Path
import re
import random
import shutil
import subprocess
import time
from unittest.mock import patch
from .drain import add_writer
from .league import ROOT,arena,b,command_hash,sha,freeze
from .teachers import generate

HERE=Path(__file__).resolve().parent
LAB=HERE/'fieldlab'
ARENA=ROOT/'field'
POLICIES={'v110':'ref110','v111':'crimson-ii','plus':'crimson-ii-plus','fort':'bastion','rush':b.policy('mech'),
          'guard':b.policy('guard'),'classic':b.BASE,'waves':'ref110','shelter':'bastion'}
SUBSETS={'diagnostic':[3,6,11,12,20,23,38,39],'compact':[3,6,12,20,23,38],'cases':[12,20,23]}
RELEASE20='net0+seaPier+seaM0+seaScale+seaMass+watchdog+seaStable'
RELEASE21=RELEASE20+'+seaWard+seaVault+seaHoldback+seaTutor+seaStaged'
TOWN_RIVALS={'v020':RELEASE20, 'hold':RELEASE20+'+seaStudentHold', 'press':RELEASE20+'+seaStudentPress'}
TOWN_RIVALS['v021']=RELEASE21
TOWN_RIVALS['lesson']='net0+seaSpar'
POLICIES.update({k:POLICIES['v111'] for k in TOWN_RIVALS})


def change(path,before,after):
    text=path.read_text('utf8')
    if text.count(before)!=1: raise ValueError((path,before,text.count(before)))
    path.write_text(text.replace(before,after),'utf8',newline='\n')


def prepare_field(root):
    out=generate(root)
    add_writer(out)
    for p in LAB.glob('*.java'):shutil.copyfile(p,out/p.name)
    orders=b.HOME/'core/src/main/java/com/corrodinggames/rts/game/ai/strategy/AiOrders.java'
    shutil.copyfile(orders,out/orders.name)
    path=out/orders.name
    change(path,'import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;',
           'import com.corrodinggames.rts.game.ai.custom.util.AiUpgrades;\nimport com.corrodinggames.rts.game.ai.custom.training.Dispatch;')
    for instruction,record in [
        ('context.command(factory).setActionId(action.getQueueId());','factory,type,"train",0,0'),
        ('context.command(unit).setActionId(action.getQueueId());','unit,null,"upgrade",0,0'),
        ('context.command(builder).setBuildTarget(x, y, type, action.getQueueSize());','builder,type,"build",x,y')]:
        change(path,instruction,instruction+'\n        Dispatch.receipt(context,'+record+');')
    change(path,'context.command(units).setRepairTarget(target);',
           'context.command(units).setRepairTarget(target);\n        for (var u:units) Dispatch.receipt(context,u,target.r(),"help",target.posX,target.posY);')
    path=out/'TrainingStrategy.java'
    change(path,'private Budget ledger;', 'private Budget ledger;\n    private Dispatch dispatch;')
    change(path,'ledger=Budget.create(team,home,pools);',
           'ledger=Budget.create(team,home,pools);\n            dispatch=Dispatch.open(team,home,pools,center);')
    for pre,call in [('seen','referenceEconomy.update(context,own,seen);'),
                     ('visible','crimson.update(context, own, visible);')]:
        change(path,call,'''if (dispatch!=null) dispatch.begin(context,own,'''+pre+''');
            '''+call+'''
            if (dispatch!=null) dispatch.finish(context);''')
    if (LAB/'hooks.py').exists():
        from .fieldlab.hooks import inject
        inject(out,change)
    if root.name.startswith(('sea_','town_')):
        from .tidework.hooks import install
        install(out,change)
    if root.name.startswith('town_'):
        from .town.wiring import install as add_town
        add_town(out,change)
    return out


def build(name):
    root=ARENA/'build'/name
    root.mkdir(parents=True,exist_ok=False)
    src=prepare_field(root)
    with patch.object(b,'SRC',src):
        classes=b.compile_sources(root,False)
    if name.startswith('town_room'):
        from .town.host import HOST
        shutil.copytree(HOST/'classes',classes,dirs_exist_ok=True)
    meta=dict(engine=b.fingerprint(classes),base=arena.engine_fingerprint(),
              sources={p.name:sha(p) for p in sorted(src.glob('*.java'))})
    arena.write(root/'build.json',meta)
    print('Build',name,meta['engine'],flush=True)
    return classes,meta['engine']


def verified(loc,r,launch):
    cmd=[*launch(loc), '--verify-replay',Path(r['replay']).name,str(r['ticks'])]
    # The native single-player game uses teamUnitCapSinglePlayer. Standalone playback
    # reads teamUnitCapHostedGame. Pin only the private verifier to the live room cap.
    caps=set(re.findall(r'Unit cap is now: (\d+)',(loc/'engine.log').read_text('utf8',errors='replace')))
    if len(caps)!=1:raise ValueError(('ambiguous live unit limit',loc,caps))
    live=caps.pop()
    saved=(loc/'preferences.toml').read_text('utf8')
    if f'teamUnitCapSinglePlayer = "{live}"' not in saved:
        raise ValueError('room cap not reproduced by preferences')
    corrected,n=re.subn(r'teamUnitCapHostedGame = "\d+"',f'teamUnitCapHostedGame = "{live}"',saved)
    if n!=1:raise ValueError('hosted limit is missing')
    target=loc/'check-room'
    (target/'replays').mkdir(parents=True,exist_ok=True)
    (target/'preferences.toml').write_text(corrected,'utf8')
    src=loc/r['replay']
    copy=target/'replays'/src.name
    if not copy.exists():shutil.copyfile(src,copy)
    digest=sha(src)
    if sha(copy)!=digest:raise ValueError('verifier input mismatch')
    cmd=[f'-Dlaunch.dir={target}' if item.startswith('-Dlaunch.dir=') else item for item in cmd]
    # The watchdog bounds process failure only. Replaying a dense late-game fixture
    # can take longer than seven real minutes, particularly under concurrent load.
    budget=max(420,round(r['ticks']/240),round(2.5*r.get('wall_seconds',0)))
    proc=subprocess.run(cmd,cwd=target,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=budget)
    with gzip.open(loc/'verification.log.gz','wb',compresslevel=1) as fh: fh.write(proc.stdout)
    s=proc.stdout
    return (proc.returncode==0 and sha(copy)==digest and re.findall(rb'Replay: Unit cap: (\d+)',s)==[live.encode()]
            and b'RWAI_REPLAY_OK' in s and b'end of replay block found' in s
            and b"checksums don't match" not in s and b'This replay might be out of sync' not in s)


def jobs(args,maps):
    if args.maps in ('pilot','external','basins','coastal','interior','isles','uplands','blind_sea','blind_land','tryout','independent','district','town_pilot'):
        out=[]
        from .layouts import FOLDER
        for row in maps:
            if args.maps in ('pilot','external','blind_sea','blind_land','tryout','independent','district','town_pilot'):
                if args.maps=='independent':
                    if not row['split'].startswith('blind_'):continue
                elif row['split']!=args.maps:continue
            else:
                regions={'basins':('causeway','strait','archipelago'),'coastal':('inlets','causeway'),
                         'interior':('valley','gates','inlets'),'isles':('strait','archipelago'),'uplands':('valley','gates')}
                if row['split']!='external' or row['style'] not in regions[args.maps]:continue
                row=dict(row,split='reused')
            path=FOLDER/row['name']
            if sha(path)!=row['sha']:raise ValueError('map changed')
            for opp in args.against.split(','):
                for seed in map(int,args.seeds.split(',')):
                    for s in (0,1):
                        pair=[POLICIES[args.base],POLICIES[opp]]
                        if s:pair.reverse()
                        # Paired worlds share the same seed. External variants and families use distinct seeds.
                        game_seed=seed+row['id'] if args.maps!='pilot' else seed
                        match=arena.spec('maps/skirmish/'+row['name'],*pair,game_seed,args.seconds,income=args.income,wall_seconds=240)
                        for arm in args.arms.split(','):
                            out.append(dict(map=row['id'],family=row['family'],split=row['split'],style=row['style'],
                                            seat=row['seat'],side=s,opp=opp,arm=arm,match=match))
        if not out:raise ValueError('missing layouts')
        return out
    ids=[i for i,m in enumerate(maps) if m['split']=='train'] if args.maps=='sea_league' else SUBSETS.get(args.maps)
    if ids is None:
        if args.maps[0].isdigit(): ids=[int(i) for i in args.maps.split(',')]
        else:ids=[m['id'] for m in maps if m['split'] in args.maps.split('+')]
    if not ids or len(set(ids))!=len(ids) or any(not 0<=i<len(maps) or maps[i]['split']=='test' for i in ids):
        raise ValueError('Bad set or sealed maps')
    schedule=[]
    rivals={}
    if args.league:
        if args.maps not in ('train','sea_league') or len(ids)<20 or ',' in args.arms or args.base!='v111' or args.seats!='1':
            raise ValueError('Use one actor on the training split with both seat assignments')
        rng=random.Random(int(args.seeds))
        rng.shuffle(ids)
        if args.maps=='sea_league':
            water={0,2,5,7,10,14,15,18,26,30,35,36,41,48}
            ids=[i for i in ids if i in water][:12]+[i for i in ids if i not in water and i not in (27,32,43)][:8]
            rng.shuffle(ids)
        else:
            ids=ids[:20]
        labels=['history']*6+['v111','v111','v110','v110','classic']+['guard','rush','fort','fort','rush']+['early']*4
        rng.shuffle(labels)
        rivals=dict(zip(ids,labels))
    for i in ids:
        nums=int(re.search(r'p(\d+)',b.MAPS[i])[1])
        for seat in [int(a) for a in args.seats.split(',') if int(a)<nums and int(a)>0]:
            for opp in ([rivals[i]] if rivals else args.against.split(',')):
                for seed in map(int,args.seeds.split(',')):
                    for side in [0,1]:
                        players=[POLICIES[args.base],POLICIES['v111' if opp in ('history','early') else opp]]
                        if side:players.reverse()
                        match=arena.spec('maps/skirmish/'+b.MAPS[i],*players,seed,args.seconds,income=args.income,wall_seconds=240)
                        for arm in args.arms.split(','):
                            schedule.append(dict(map=i,family=maps[i]['family'],split=maps[i]['split'],seat=seat,
                                                side=side,opp=opp,arm=arm,match=match))
    if not schedule: raise ValueError('Empty schedule')
    return schedule


def check_space(planned):
    existing=sum(p.stat().st_size for p in ROOT.rglob('*') if p.is_file())
    if existing+planned*4*2**20>=15*2**30 or shutil.disk_usage(ROOT).free<20*2**30:
        raise RuntimeError(f'Pause at {existing} bytes for local storage review')
    return existing


def launch(args):
    maps=freeze()
    layouts=args.maps in ('pilot','external','basins','coastal','interior','isles','uplands','blind_sea','blind_land','tryout','independent','district','town_pilot')
    if args.name.startswith('town_') and args.maps[0].isdigit() and '1' in args.maps.split(',') and not args.league:
        # Big Island was disclosed by a user replay. It is now for diagnostic matches only.
        maps=[dict(m,split='exposed') if m['id']==1 else m for m in maps]
    if layouts:
        from .layouts import ASSETS,MANIFEST
        if args.maps in ('tryout','independent') or args.maps.startswith('blind_'):
            from .tidework.worlds import MANIFEST
        if args.maps in ('district','town_pilot'):
            from .town.worlds import MANIFEST
        maps=arena.read(MANIFEST)
    root=ARENA/args.name
    group=jobs(args,maps)
    if getattr(args,'course',None):
        from .town.course import arrange
        group=arrange(group,args)
    if getattr(args,'credits',4000)!=4000:
        if not args.build.startswith('town_') or args.credits!=5000:raise ValueError('Unsupported credits fixture')
        for spec in group:spec['match']['role_fixture']='both-5000'
    if not all(re.fullmatch(r'[A-Za-z0-9_-]+',n) for n in (args.name,args.build)):
        raise ValueError('Bad directory')
    if args.seconds>7200 or args.workers<1: raise ValueError('Invalid pilot config')
    if args.seconds>1800:
        for item in group: item['match']['wall_seconds']=max(480,args.seconds//4)
    if args.name.startswith('town_'):
        from .town.wiring import capacity
        capacity(ARENA,len(group))
    elif args.build.startswith('sea_'):
        from .tidework.hooks import capacity
        capacity(ARENA,len(group))
    else:check_space(len(group))
    dest=ARENA/'build'/args.build
    if not dest.exists():classes,engine=build(args.build)
    else:
        classes=dest/'classes'
        engine=b.fingerprint(classes)
        if arena.read(dest/'build.json')['engine']!=engine:raise ValueError('Changed engine')
    root.mkdir(parents=True,exist_ok=args.resume)
    models={}
    for pair in args.model:
        key,raw=pair.split('=',1)
        if not re.fullmatch('[A-Za-z0-9_-]+',key):raise ValueError(key)
        file=root/(key+'.bin')
        if not args.resume:shutil.copyfile(raw,file)
        if sha(file)!=sha(Path(raw)):raise ValueError('Model changed')
        models[key]=sha(file)
    plan=dict(engine=engine,build=args.build,maps=maps,jobs=group,models=models,clock=args.clock or args.seconds,
              schema=2,runner=sha(Path(__file__)),source='native ai games only')
    if args.name.startswith('town_'):
        plan['rival_modes']={q:TOWN_RIVALS[q] for q in sorted(set(g['opp'] for g in group)) if q in TOWN_RIVALS}
        if getattr(args,'course',None):plan['stage_clock']='absolute_tick_plus_continuation'
    if args.resume:
        old=arena.read(root/'plan.json')
        for k in plan:
            if k!='runner' and old[k]!=plan[k]:raise ValueError('Incompatible plan '+k)
    else:arena.write(root/'plan.json',plan)
    native=arena.launch_arguments
    def command(d,**kw):
        item=group[int(d.name.split('-')[-1])]
        s=item['side']
        team,other=([0,item['seat']][s],[0,item['seat']][1-s])
        # A mid-game continuation receives the original elapsed time in AiContext.tick().
        # Do not terminate optional orders when that absolute value crosses the drill duration.
        horizon=args.seconds if 'stage' not in item else item['stage']+args.seconds+1
        opt=['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC',
             f"-Drwai.secondSeat={item['seat']}",f'-Dct3.seconds={horizon}',
             f"-Dfield.seed={item['match']['seed']*101+item['map']*11+s}",
             f"-Dfield.mode.{team}={item['arm']}",f"-Dct3.rival.{team}={other}"]
        for key in models:opt.append(f'-Dfield.net.{key}={root/(key+".bin")}')
        if args.clock:opt.append(f'-Dfield.clock={args.clock}')
        if 'stage' in item:
            opt.extend([f"-Dtown.offset={item['stage']*60}",f"-Dtown.source={root/(item['input']+'.bin')}"])
        if item['opp'] in ('waves','shelter'):
            opt.append(f"-Dspar.{other}={item['opp']}")
        if item['opp'] in TOWN_RIVALS:
            opt.extend([f"-Dfield.mode.{other}={TOWN_RIVALS[item['opp']]}",f"-Dfield.quiet.{other}=true",
                        f"-Dct3.rival.{other}={team}"])
        if item['opp'] in ('history','early'):
            other_mode='net'+item['opp']
            if args.maps=='sea_league' and item['opp']=='history':
                other_mode+='+seaPier+seaM0+seaScale+seaMass'
            opt.extend([f"-Dfield.mode.{other}={other_mode}",f"-Dfield.quiet.{other}=true",
                        f"-Dct3.rival.{other}={team}"])
        a=native(d,**kw)
        if layouts:
            a=[f'-Drwx.assetsDir={ASSETS}' if x.startswith('-Drwx.assetsDir=') else x for x in a]
        k=a.index('-cp')+1
        a[k]=str(classes)+os.pathsep+a[k]
        return a[:1]+opt+a[1:]
    def play(i):
        spec=group[i]
        loc=arena.job(root,i)
        j=spec['match']
        s=spec['side']
        cached=loc/'audit.json'
        if args.resume and cached.exists():
            prev=arena.read(cached)
            if (prev['index']!=i or arena.read(loc/'match.json')!=j or
                sha(loc/'replays/match.replay')!=prev['replay'] or sha(loc/'engine.log')!=prev['log']):
                raise ValueError('Bad checkpoint')
            return prev
        if shutil.disk_usage(root).free<20*2**30:raise RuntimeError('Disk space')
        if args.resume and (loc/'result.json').is_file():r=arena.read(loc/'result.json')
        else:r=arena.run_match(j,loc)
        if r['status']!='valid':raise ValueError((loc,r))
        txt=(loc/'engine.log').read_text('utf8',errors='replace')
        seat=[0,spec['seat']][s]
        expected=[1.5 if a=='crimson-ii-plus' else 1 for a in j['policies']]
        # Version 96 serializes balances as integer credits. Stage fixtures pass through a native load.
        expected_credits=[int(v) for v in spec['initial']] if 'stage' in spec else [getattr(args,'credits',4000)]*2
        if (r['fog']!='line-of-sight' or r['start_credits']!=expected_credits or r['peace_seconds']!=0
                or r.get('seats')!=[0,spec['seat']] or r.get('team_income_factors')!=expected
                or r['income']!=args.income or j['map']!=r['map'] or j['seed']!=r['seed']
                or 'Exception in thread' in txt or 'CT3_FALLBACK' in txt
                or f"FIELD_START {seat} {spec['arm']} " not in txt
                or re.findall(r'Remainding commands: (\d+)',txt)!=['0']):
            raise ValueError('Bad room, policy or writer '+str(loc))
        if layouts and (r.get('start_units')!=[1,1] or r.get('starting_visible_enemies')!=[0,0]
                        or f"FIELD_START {seat} {spec['arm']} true" not in txt):
            raise ValueError('Bad public spawn '+str(loc))
        if spec['opp'] in ('history','early') and not re.search(
                rf"^FIELD_START {1-seat} net{spec['opp']}(?:\+seaPier\+seaM0\+seaScale\+seaMass)? (true|false)$",txt,re.M):
            raise ValueError('No opponent model')
        if spec['opp'] in TOWN_RIVALS:
            mode=TOWN_RIVALS[spec['opp']]
            other=0 if seat else spec['seat']
            if f"FIELD_START {other} {mode} " not in txt:raise ValueError('Missing frozen opponent')
            if spec['opp']=='lesson' and f'LESSON_START {other} ' not in txt:raise ValueError('Opponent did not load')
        if 'stage' in spec and (r.get('role_fixture')!='recorded-stage' or 'RECREATED_STATE ' not in txt):
            raise ValueError('Incorrect reconstruction')
        replay=loc/r['replay']
        why=None
        try:n,digest=command_hash(replay)
        except ValueError as e:n,digest,why=0,None,str(e)
        start=time.monotonic()
        ok=verified(loc,r,command)
        outcome=r['outcome']
        if outcome=='win' and r['winner']!=s:outcome='loss'
        row=dict(index=i,**{k:v for k,v in spec.items() if k!='match'},team=seat,seed=r['seed'],
                 verified=ok and why is None,reason=why,commands=n,command_sha=digest,
                 replay=sha(replay),log=sha(loc/'engine.log'),outcome=outcome,ticks=r['ticks'],wall=r['wall_seconds'],
                 verify_seconds=round(time.monotonic()-start,3),issued=txt.count('\nF_APPLY '),
                 frames=txt.count('\nF_OBS '),rejections=txt.count('\nF_REJECT '))
        arena.write(cached,row)
        return row
    t=time.monotonic()
    rows=[]
    with patch.object(arena,'launch_arguments',command),ThreadPoolExecutor(args.workers) as pool:
        queue=[pool.submit(play,i) for i in range(len(group))]
        try:
            for f in as_completed(queue):
                row=f.result()
                rows.append(row)
                if len(rows)%10==0 or len(rows)==len(group):
                    info=dict(done=len(rows),total=len(group),bad=sum(not x['verified'] for x in rows),
                              elapsed=round(time.monotonic()-t,1))
                    print(info,flush=True);arena.write(root/'status.json',info)
        except BaseException:
            for future in queue:future.cancel()
            raise
    if engine!=b.fingerprint(classes) or any(sha(root/(k+'.bin'))!=v for k,v in models.items()):
        raise ValueError('Build or weights changed')
    rows.sort(key=lambda r:r['index'])
    hist={arm:Counter(r['outcome'] if r['verified'] else 'invalid' for r in rows if r['arm']==arm)
          for arm in args.arms.split(',')}
    print(hist,flush=True)
    arena.write(root/'report.json',dict(summary=hist,plan=sha(root/'plan.json'),rows=rows))


def parser():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('name')
    p.add_argument('--build',required=True)
    p.add_argument('--maps',default='diagnostic')
    p.add_argument('--base',default='v111',choices=['v111','v110','plus'])
    p.add_argument('--against',default='v111')
    p.add_argument('--arms',default='plain')
    p.add_argument('--seeds',default='36018')
    p.add_argument('--seats',default='1')
    p.add_argument('--income',type=float,default=2.5)
    p.add_argument('--credits',type=int,choices=[4000,5000],default=4000)
    p.add_argument('--seconds',type=int,default=900)
    p.add_argument('--clock',type=int)
    p.add_argument('--workers',type=int,default=6)
    p.add_argument('--model',action='append',default=[])
    p.add_argument('--resume',action='store_true')
    p.add_argument('--league',action='store_true')
    return p


if __name__=='__main__':
    launch(parser().parse_args())
