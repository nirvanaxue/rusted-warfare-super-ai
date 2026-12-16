"""Deterministic original skirmish layouts for the simulator. Reference only local tilesets."""
import base64
from collections import deque
import zlib
import math
from pathlib import Path
import random
import shutil
import struct
import xml.etree.ElementTree as ET
from .league import b,arena,sha

ASSETS=b.ROOT/'.local/field_maps/assets'
FOLDER=ASSETS/'maps/skirmish'
MANIFEST=Path(__file__).with_name('layouts.json')
GROUND,SEA,STONE,MINE=1,101,201,305
STYLES=['valley','gates','inlets','causeway','strait','archipelago']


def layout(family,variant):
    """Independent generator seeds for base layouts. Two correlated variants per family."""
    pilot=family<0
    style=STYLES[(-family-1 if pilot else family//4)%6]
    param=(family%4 if not pilot else 1)
    rng=random.Random(614613+family*7121)
    width=[100,120,148,179][param]+rng.randrange(0,9)
    height=[82,104,100,130][param]+rng.randrange(0,9)
    vertical=variant==1
    size=width*height
    cells=[GROUND]*size
    q=lambda x,y:x+width*y
    def mirror(x,y):return width-1-x,height-1-y
    def put(x,y,t):
        if 0<=x<width and 0<=y<height:
            cells[q(x,y)]=cells[q(*mirror(x,y))]=t
    def ellipse(x,y,rx,ry,t):
        for u in range(int(x-rx),int(x+rx)+1):
            for v in range(int(y-ry),int(y+ry)+1):
                if ((u-x)/rx)**2+((v-y)/ry)**2<=1:put(u,v,t)
    def line(x,y,x2,y2,r,t):
        length=max(abs(x2-x),abs(y2-y),1)
        for k in range(length+1):
            ellipse(round(x+(x2-x)*k/length),round(y+(y2-y)*k/length),r,r,t)
    a=(rng.randint(10,15),rng.randint(15,height//2-5))
    c=(width//2,height//2)
    gap=rng.randrange(6,11)
    if style=='valley':
        for i in range(4+param):
            ellipse(rng.randint(14,c[0]-4),rng.randint(7,height-8),rng.randint(3,11),rng.randint(4,10),STONE)
        line(*a,*c,gap,GROUND)
    if style=='gates':
        for v in range(height):
            x=round(c[0]+4*math.cos(v/14))
            for u in range(x-5,x+5):
                if min(abs(v-c[1]),abs(v-height//5))>gap//2:put(u,v,STONE)
        ellipse(c[0]//2,c[1],6,10+param,STONE)
        for y in [height//5,c[1]]:line(c[0]-15,y,c[0]+15,y,4,GROUND)
    if style=='inlets':
        ellipse(c[0],0,int(width*.25),height//3,SEA)
        for i in range(2+param):
            ellipse(rng.randint(22,c[0]),rng.randint(4,18),rng.randint(8,13),rng.randint(7,15),SEA)
        line(*a,*c,6,GROUND)
    if style=='causeway':
        for y in range(height):
            x=round(c[0]+6*math.sin(y/12))
            for u in range(x-13,x+13):put(u,y,SEA)
        bridge=height//2 if param in (0,2) else height//4
        line(c[0]-25,bridge,c[0]+25,bridge,3+param%3,GROUND)
        if param==2:line(c[0]-22,8,c[0]+22,8,4,GROUND)
    if style=='strait':
        for y in range(height):
            shoreline=round(c[0]-width*(.1+.018*param)+4*math.cos(y/12))
            for x in range(shoreline,c[0]+1):put(x,y,SEA)
        if param>=2:ellipse(c[0],height//4,7,10,GROUND)
    if style=='archipelago':
        cells[:]=[SEA]*size
        ellipse(a[0]+7,a[1],20+param*2,16+param,GROUND)
        ellipse(width//4,height-18,16,14,GROUND)
        ellipse(c[0],c[1],9+param*2,12,GROUND)
        if param>0:ellipse(c[0],11,8,8,GROUND)
    ellipse(*a,14,14,GROUND)
    if style in ('valley','gates','inlets','causeway'):
        line(a[0],a[1],a[0],c[1],5,GROUND)
        if style!='causeway':line(a[0],c[1],c[0],c[1],4,GROUND)
    starts=[a,mirror(*a)]
    mines=[]
    def deposit(x,y):
        if x<4 or x>=width-4 or y<4 or y>=height-4:return False
        if any(cells[q(x+u,y+v)]!=GROUND for u in range(-2,3) for v in range(-2,3)):return False
        b=mirror(x,y)
        if math.dist((x,y),b)<7 or any(math.dist(z,m)<7 for z in ((x,y),b) for m in starts+mines):return False
        mines.extend([(x,y),b])
        return True
    if variant: rng=random.Random(829201+family*131)
    angle=rng.choice((-.8,.8,1.57,0))
    deposit(round(a[0]+9*math.cos(angle)),round(a[1]+9*math.sin(angle)))
    if param in (0,3):deposit(a[0],a[1]-10)
    if style=='archipelago':deposit(width//4,height-18)
    if style=='strait' and param>=2:deposit(c[0],height//4)
    if style in ('gates','inlets','valley','archipelago'):deposit(c[0]-5,c[1])
    target=[5,7,11,16][param]
    for _ in range(4000):
        if len(mines)>=2*target:break
        deposit(rng.randrange(5,c[0]),rng.randrange(5,height-5))
    assert len(mines)>=8 and math.dist(mines[0],a)<14
    seen={a}
    work=deque(seen)
    while work:
        x,y=work.popleft()
        for loc in [(x-1,y),(x+1,y),(x,y-1),(x,y+1)]:
            if loc in seen or not (0<=loc[0]<width and 0<=loc[1]<height):continue
            if cells[q(*loc)]==GROUND:
                work.append(loc);seen.add(loc)
    connected=starts[1] in seen
    assert connected==(style not in ('strait','archipelago')),(family,variant,style)
    assert sum(m in seen for m in mines)>=1
    seat=3 if variant else 1
    items=[0]*size;units=[0]*size
    for m in mines:items[q(*m)]=MINE
    units[q(*starts[0])]=407
    units[q(*starts[1])]=506 if variant else 452
    # Native skirmish openings count builders separately from the two command centres.
    bx,by=a[0]+5,a[1]
    units[q(bx,by)]=402
    units[q(*mirror(bx,by))]=501 if variant else 447
    if vertical:
        cells,items,units=([arr[q(x,y)] for x in range(width) for y in range(height)]
                           for arr in (cells,items,units))
        width,height=height,width
    xml=ET.Element('map',version='1.0',orientation='orthogonal',width=str(width),height=str(height),
                   tilewidth='20',tileheight='20',renderorder='right-down')
    for first,ts in [(1,'terrain/Sand'),(101,'terrain/Water'),(201,'terrain/Lava'),(301,'misc'),(401,'units')]:
        ET.SubElement(xml,'tileset',firstgid=str(first),source=ts+'.tsx')
    for label,arr in [('Ground',cells),('Items',items),('Units',units)]:
        l=ET.SubElement(xml,'layer',name=label,width=str(width),height=str(height))
        raw=struct.pack('<'+'I'*size,*arr)
        ET.SubElement(l,'data',encoding='base64',compression='zlib').text=base64.b64encode(zlib.compress(raw,9)).decode()
    info=ET.SubElement(ET.SubElement(xml,'objectgroup',name='Triggers',visible='0'),'object',
                       id='1',name='map_info',x='20',y='20',width='90',height='30')
    ET.SubElement(ET.SubElement(info,'properties'),'property',name='type',value='skirmish')
    key=f"FieldLabB_{'pilot' if pilot else 'external'}_{abs(family):02d}_{variant}.tmx"
    contents=ET.tostring(xml,encoding='utf-8',xml_declaration=True)
    file=FOLDER/key
    if file.exists() and file.read_bytes()!=contents:raise ValueError('file collision')
    if not file.exists():file.write_bytes(contents)
    return dict(id=1000+family*2+variant,name=key,style=style,seat=seat,variant=variant,family=1000+family,
                split='pilot' if pilot else 'external',mines=len(mines),water=round(cells.count(SEA)/size,4),
                connected=connected,width=width,height=height,sha=sha(file))


def generate():
    if not ASSETS.exists():
        ASSETS.parent.mkdir(parents=True,exist_ok=True)
        shutil.copytree(b.HOME/'assets',ASSETS)
    result=[layout(i,v) for i in range(-6,24) for v in [0,1]]
    if len(set(r['sha'] for r in result))!=len(result):raise ValueError('Duplicate maps')
    if MANIFEST.exists() and arena.read(MANIFEST)!=result:raise ValueError('Frozen manifest changed')
    if not MANIFEST.exists():arena.write(MANIFEST,result)
    return result


if __name__=='__main__':print(len(generate()),sha(MANIFEST))
