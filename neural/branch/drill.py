"""Controlled matchups in a locally generated practice map. Synthetic tasks are kept
apart from both the held-out natural contacts and normal-game evaluations."""
from __future__ import annotations
from .host import *
from ..layouts import FOLDER
from xml.etree import ElementTree as ET
import zlib,struct,base64,random
GUN='mechMinigun';BEAM='mechLaser';AA='mechMissile';TANK='heavyTank'
JET='amphibiousJet';WING='heavyInterceptor';SALVO='missileAirship';GUNSHIP='gunShip'
ART='mechArtillery'
PAIRS=[
    ('mech',[GUN]*3,[GUN]*3),
    ('mixed',[GUN,GUN,BEAM,AA],[TANK]*6+[ART]),
    ('range',[ART,ART,TANK,TANK,AA],[TANK]*6),
    ('screens',[TANK]*4+[BEAM,GUN],[GUN]*3+[ART]),
    ('escort',[WING]*4+[JET,JET],[WING]*4+[GUNSHIP,GUNSHIP]),
    ('turn',[WING]*5,[WING]*5),
    ('salvo',[WING]*4+[SALVO,SALVO],[WING]*3+[SALVO,SALVO]),
    ('harass',[JET,JET,WING],[TANK,'builder',AA,'extractorT1']),
    ('shore',[JET]*4+[WING],[WING]*3+['battleShip']),
    ('retreat',[JET]*3+[WING],[WING]*4+['missileShip']),
    ('break',[TANK]*3+[GUN,BEAM,ART],['c_turret_t2_gun','c_turret_t2_gun','builder',TANK,TANK]),
    ('mortar',[GUN,BEAM,ART,ART],[GUN,GUN,TANK,TANK])]

def layout(water):
    # Unobstructed fronts, same base income. No contact with starting units.
    w,h=151,105
    root=ET.Element('map',orientation='orthogonal',version='1.0',width=str(w),height=str(h),
                        tilewidth='20',tileheight='20',renderorder='right-down')
    for start,sheet in [(1,'terrain/Sand'),(101,'terrain/Water'),(201,'terrain/Lava'),(301,'misc'),(401,'units')]:
        ET.SubElement(root,'tileset',firstgid=str(start),source=sheet+'.tsx')
    surface=[101 if water and 42<x<108 else 1 for y in range(h)for x in range(w)]
    items=[0]*(w*h);units=items.copy()
    for x,y in [(14,52),(25,42),(23,64),(30,29),(32,73),(37,49)]:
        items[y*w+x]=items[(h-y-1)*w+w-x-1]=305
    for x,y,u in [(10,52,407),(11,56,402),(140,52,452),(139,48,447)]:units[y*w+x]=u
    for n,layer in [('Ground',surface),('Items',items),('Units',units)]:
        e=ET.SubElement(root,'layer',name=n,width=str(w),height=str(h))
        ET.SubElement(e,'data',encoding='base64',compression='zlib').text=base64.b64encode(zlib.compress(struct.pack('<'+'I'*len(layer),*layer),9)).decode('ascii')
    obj=ET.SubElement(ET.SubElement(root,'objectgroup',name='Triggers',visible='0'),'object',id='1',name='map_info',x='20',y='20',width='90',height='30')
    ET.SubElement(ET.SubElement(obj,'properties'),'property',name='type',value='skirmish')
    name='Crimson_Squad_'+('water' if water else 'land')+'.tmx'
    raw=ET.tostring(root,encoding='utf-8',xml_declaration=True)
    path=FOLDER/name
    if not path.exists():path.write_bytes(raw)
    if path.read_bytes()!=raw:raise ValueError('layout changed')
    return dict(id=31600+int(water),family=31600+int(water),name=name,sha=sha(path),terrain='water' if water else 'land')
def generators():
    java,lib=arena.paths()
    out=ROOT/'maker';out.mkdir(exist_ok=True)
    text=(A/'build/town_roomX24/sources/RoleFixture.java').read_text('utf8')
    text=text.replace('if(key.equals("recorded-stage")){','''if(key.equals("branch-drill")){
            try{DrillSeed.write(game);}catch(Exception e){throw new RuntimeException(e);}
            return;
        }
        if(key.equals("recorded-stage")){''')
    source=out/'RoleFixture.java';source.write_text(text,'utf8')
    subprocess.run([java.with_name('javac.exe'),'-encoding','UTF-8','-proc:none','-cp',str(lib/'*'),'-d',out,HERE/'DrillSeed.java',source],check=True)
    return out

def cases(pair,side,count,seed,holdout):
    name,ours,theirs=pair
    rng=random.Random(seed)
    plan={}
    for i in range(count):
        tick=36000+i*150
        dist=rng.randrange(148,248) if name not in ('range','mortar','break') else rng.randrange(181,300)
        actors=[]
        for k,types in [(side,ours),(1-side,theirs)]:
            sign=1 if k==0 else -1
            w=rng.randint(46,67)
            use=types.copy()
            if rng.random()<.27 and len(use)>3:use=use[:-1]
            if holdout and name in ('mech','mixed','screens','range','break','mortar'):
                use.append(TANK)
            elif holdout and name not in ('shore','retreat'):use.append(WING)
            rng.shuffle(use)
            for j,kind in enumerate(use):
                back=kind in [ART,BEAM,SALVO,'builder','extractorT1']
                x=1510-sign*(dist/2+rng.randint(-21,21)+(56 if back else 0))
                y=1050+(j-(len(use)-1)/2)*w+rng.randint(-9,9)
                if kind.startswith('c_turret') or kind=='extractorT1':
                    x=int(x/20)*20+10;y=int(y/20)*20+10
                hp=1 if rng.random()<.68 else rng.uniform(.52,.93)
                shield=rng.uniform(.08,.47)if j==0 or rng.random()<.27 else rng.uniform(.72,1)
                actors.append(f'{k},{kind},{x},{y},{hp:.3f},{shield:.3f}')
        plan[str(tick)]=' '.join(actors)
    return plan

def create(label,total,holdout=False):
    out=ROOT/label;out.mkdir(exist_ok=True)
    build=generators();jobs=[]
    for i,pair in enumerate(PAIRS):
        key=pair[0];lay=layout(key in ('shore','retreat'))
        for seat in [0,1]:
            seed=68149+i*200+seat*81+int(holdout)*100001
            job=spec(lay['id'],1,seed,seat,90,'v021',lay)
            job.update(lesson=key,synthetic=True,validation=holdout)
            jobs.append(job)
    put(out/'plan.json',dict(rooms=jobs,source=sha(HERE/'DrillSeed.java'),design=sha(Path(__file__)),count=total,synthetic=True))
    def launch(idx):
        info=jobs[idx];folder=out/f'room{idx:03d}';folder.mkdir(exist_ok=True)
        if (folder/'done.json').exists():return
        points=cases(PAIRS[idx//2],info['side'],total,info['seed'],holdout)
        (folder/'cases').write_text(''.join(f'{t} {line}\n'for t,line in points.items()),'utf8')
        cmd=options(folder,info,OLD);k=cmd.index('-cp')+1
        cmd[k]=str(build)+os.pathsep+cmd[k];cmd+=[info['path'],'crimson-ii','crimson-ii',str(info['seed']),'1','0','branch-drill']
        with (folder/'engine.log').open('wb')as file:
            rc=subprocess.run(cmd,cwd=folder,stdout=file,stderr=subprocess.STDOUT,timeout=180).returncode
        if 'B_SCENES_OK' not in (folder/'engine.log').read_text('utf8',errors='ignore'):raise ValueError(f'case failure {idx}')
        # Generating the states is the only objective. No score or replay claim for the seeding host.
        facts={t:[[int(t),info['side'],info['seed'],0],sha(folder/f'fork-{t}.gz')]for t in points}
        arena.write(folder/'done.json',dict(job=info,synthetic=True,points=facts,case_hash=sha(folder/'cases')))
    with ThreadPoolExecutor(max_workers=3) as pool:
        for i in pool.map(launch,range(len(jobs))):pass
    print(label,len(jobs),total)
if __name__=='__main__':create(sys.argv[1],int(sys.argv[2]),len(sys.argv)>3)
