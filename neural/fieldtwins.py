"""Audit observations and proposal probabilities before first contact while varying only the hidden opponent."""
from pathlib import Path
import argparse
import os
import re
import json
import subprocess
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch
from .field import ARENA,arena,b,verified,command_hash,sha,change


def run(name,build,model,marine=False,probe=False,town=False,staged=False,deployed=False):
    if deployed and (not staged or not town or not marine):raise ValueError('mobile tests need town and marine')
    if staged and not town:raise ValueError('staged requires town')
    dest=ARENA/name
    dest.mkdir(exist_ok=False)
    frozen=ARENA/'build'/build
    original=frozen/'classes'
    if b.fingerprint(original)!=arena.read(frozen/'build.json')['engine']:raise ValueError('version mismatch')
    file=dest/'TrainingStrategy.java'
    file.write_bytes((frozen/'sources/TrainingStrategy.java').read_bytes())
    hook='public void onEconomy(AiContext context, float elapsedFrames) {'
    change(file,hook,hook+'''
        if (context.team().teamId==1 && Boolean.getBoolean("test.freezeOpponent")) return;
        if (context.team().teamId==0 && !context.visibleEnemies().isEmpty())
            System.out.println("CONTACT_TIME "+context.tick());''')
    java,lib=arena.paths()
    classes=dest/'classes'
    classes.mkdir()
    sources=[file]
    if probe:
        if not marine:raise ValueError('Probe requires the maritime controller')
        economy=dest/'CrimsonEconomy.java'
        economy.write_bytes((frozen/'sources/CrimsonEconomy.java').read_bytes())
        marker='            plan.sea.collect(c,plan,own,seen);'
        change(economy,marker,marker+'''
            if (plan.sea.team==0 && (now-25)%150==0 && !workers.isEmpty() && plan.sea.choice.prediction!=null) {
                for(var site:plan.sea.sites)if(site.remote()) {
                    double priority=plan.sea.choice.prediction.cost(site,workers.getFirst());
                    System.out.println("PROBE_SITE "+now+" "+site.id()+" "+priority);
                }
            }''')
        if town:
            row='            plan.town.frame(c,own,seen);'
            change(economy,row,row+'''
            if(plan.fieldTeam==0 && now%150==25 && plan.town.plots.model!=null){
                Town z=plan.town;
                for(var type:List.of(z.hangar,z.fab,z.aa,z.gun))for(int i=-2;i<3;i++){
                    PointF pt=new PointF(z.home.x+150*z.fx+60*i*z.fy,z.home.y+150*z.fy-60*i*z.fx);
                    var plot=new TownGrid.Plot(pt,z.front(pt.x,pt.y),z.flank(pt.x,pt.y),distance(pt,z.home));
                    float score=z.plots.model.choose(type,plot);
                    System.out.println("PROBE_PLOT "+now+" "+type.v()+" "+i+" "+score);
                }
            }''')
        sources.append(economy)
    subprocess.run([java.with_name('javac.exe'),'-encoding','UTF-8','-proc:none',
                    '-cp',str(original)+os.pathsep+str(lib/'*'),'-d',classes,*sources],check=True)
    fore=ARENA/'weights/look0/forecast.bin'
    policy=ARENA/'weights'/model/'actor.bin'
    cross=ARENA/'weights/sea_cross_m0/cross.bin'
    mode='netAudit'
    extra=[]
    if town:
        from .town.gate import PROTOCOL
        record=arena.read(PROTOCOL)
        if staged:
            revision=arena.read(ARENA/'town_follow.json')
            if revision['earlier']!=sha(PROTOCOL) or revision['previous']!=record['candidate']:
                raise ValueError('wrong parent')
            record=dict(revision,candidate=revision['revised'])
        if deployed:
            shipping=arena.read(b.ROOT/'android/models/manifest.json')
            if shipping['build']!=build or not shipping['arm'].startswith(record['candidate']+'+seaRelay'):
                raise ValueError('check deployment identity')
            current=dict(record['files'])
            for k in ('clash','moves'):
                if k not in shipping['models']:continue
                active=b.ROOT/'android/models'/(k+'.bin')
                if sha(active)!=shipping['models'][k]:raise ValueError('deployed model mismatch '+k)
                current[k]=str(active)
            record=dict(shipping,candidate=shipping['arm'],files=current)
        if not marine or record['engine']!=b.fingerprint(original) or record['models']['net0']!=sha(policy):
            raise ValueError('Unregistered layout probe')
        mode=record['candidate']
        for k,v in record['files'].items():
            file=ARENA/'weights'/v
            if sha(file)!=record['models'][k]:raise ValueError('unmatched urban weights')
            extra.append(f'-Dfield.net.{k}={file}')
        extra.append('-Dfield.clock=900')
    elif marine:
        from .sea_gate import PACKAGE,LOCK
        lock=arena.read(LOCK)
        if (sha(policy)!=lock['models'][lock['controller']] or sha(cross)!=lock['models']['seaM0']
            or sha(fore)!=lock['models']['look0'] or b.fingerprint(original)!=lock['engine']):
            raise ValueError('Unregistered weights')
        mode+=PACKAGE
        extra=['-Dfield.net.seaM0='+str(cross),'-Dfield.clock=900']
    native=arena.launch_arguments
    def launch(loc,**kw):
        a=native(loc,**kw)
        k=a.index('-cp')+1
        a[k]=os.pathsep.join([str(classes),str(original),a[k]])
        return a[:1]+['-XX:ActiveProcessorCount=2','-XX:+UseSerialGC',
                      '-Dfield.mode.0='+mode,'-Dct3.seconds=120','-Dct3.rival.0=1',
                      '-Dfield.net.look0='+str(fore),'-Dfield.net.netAudit='+str(policy),
                      '-Dtest.freezeOpponent='+str(loc.name.endswith('idle')).lower()]+extra+a[1:]
    def one(i):
        spec=arena.spec('maps/skirmish/'+b.MAPS[i],'crimson-ii','crimson-ii',31415,120,income=2.5)
        pair=[]
        for arm in ['control','idle']:
            d=dest/f'{i}-{arm}'
            r=arena.run_match(spec,d)
            if (r['status']!='valid' or r['starting_visible_enemies'][0]!=0
                or not verified(d,r,launch) or r['team_income_factors']!=[1,1]):raise ValueError(d)
            log=(d/'engine.log').read_text('utf8',errors='replace')
            contact=re.search(r'^CONTACT_TIME (\d+)',log,re.M)
            stop=int(contact[1]) if contact else r['ticks']
            digest=command_hash(d/r['replay'])[1]
            if probe:
                ref=ARENA/(name.removesuffix('_probe')+'_fog' if deployed else 'town_staged_fog' if staged else 'town_fog' if town else 'sea_fog')/d.name
                if digest!=command_hash(ref/arena.read(ref/'result.json')['replay'])[1]:
                    raise ValueError('Shadow computation altered native commands')
            pair.append((stop,log,digest))
        end=min(a[0] for a in pair)
        def prefix(log):
            rows=[]
            for line in log.splitlines():
                if not line.startswith(('F_OBS ','F_NET ','F_OPTIONS ','F_POLICY ','F_ORDER ','F_BIND ','F_APPLY ','F_REJECT ')):
                    if not marine or not line.startswith(('SEA_E ','SEA_SELECT ','SEA_PRED ','SEA_SHIP ','SEA_TRIP ','SEA_NEAR ','SEA_STOP ','SEA_GAIN ','SEA_LOST ','PROBE_SITE ','PROBE_PLOT ')):continue
                key,arg=line.split(' ',1)
                if arg.startswith('['):
                    row=json.loads(arg)
                else:
                    row=arg.split()
                    if key in ('F_ORDER','F_BIND','F_APPLY','F_REJECT'):
                        del row[2:4 if key=='F_BIND' else 3]
                    if key=='SEA_SHIP':del row[-1]
                    if key in ('SEA_TRIP','SEA_NEAR','SEA_STOP'):del row[1]
                if int(row[0])<end:rows.append((key,row))
            return rows
        a,z=map(lambda e:prefix(e[1]),pair)
        moves=[int(t) for t in re.findall(r'^CRIMSON_DISPATCH team=1 tick=(\d+)',pair[0][1],re.M) if int(t)<end]
        if not moves or 'CRIMSON_DISPATCH team=1 ' in pair[1][1] or pair[0][2]==pair[1][2]:
            raise ValueError('No hidden differences')
        return dict(map=i,until=end,enemy_dispatches=len(moves),same=a==z,
                    maritime=sum(key.startswith('SEA_') for key,row in a),
                    predictions=sum(key=='SEA_PRED' for key,row in a),
                    shadow_sites=sum(key=='PROBE_SITE' for key,row in a),
                    shadow_buildings=sum(key=='PROBE_PLOT' for key,row in a),
                    snapshots=sum(key=='F_OBS' for key,row in a),decisions=sum(key=='F_POLICY' and row[1]!=1 for key,row in a),
                    applied=sum(key=='F_APPLY' for key,row in a),first_difference=next(
                    (k for k,(x,y) in enumerate(zip(a,z)) if x!=y),None))
    with patch.object(arena,'launch_arguments',launch),ThreadPoolExecutor(2) as ex:
        rows=list(ex.map(one,(3,6,11,12,20,23,38,39)))
    print(rows)
    arena.write(dest/'report.json',dict(model=model,policy=sha(policy),forecast=sha(fore),rows=rows,
                  arm=mode,cross=sha(cross) if marine else None,probe=probe))
    if probe and not any(r['shadow_sites']>0 for r in rows):raise ValueError('No remote sites exercised')
    if not all(r['same'] and r['snapshots']>0 for r in rows) or not any(r['decisions'] for r in rows):
        raise ValueError('Invariance failed')


if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('build')
    p.add_argument('model')
    p.add_argument('--marine',action='store_true')
    p.add_argument('--probe',action='store_true')
    p.add_argument('--town',action='store_true')
    p.add_argument('--staged',action='store_true')
    p.add_argument('--deployed',action='store_true')
    a=p.parse_args()
    run(a.name,a.build,a.model,a.marine,a.probe,a.town,a.staged,a.deployed)
