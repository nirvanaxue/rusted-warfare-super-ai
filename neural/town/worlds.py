"""Balanced fresh starts for the city trial. Use local game tilesets only, no copied maps."""
from __future__ import annotations
from pathlib import Path
from collections import deque,Counter
import math
import random
from xml.etree import ElementTree as ET
import zlib,base64,struct
from ..field import sha,arena
from ..layouts import FOLDER

MANIFEST=Path(__file__).with_name('districts.json')
DRY=['split_ring','diagonal','three_passes','outer_corridor']
SEA=['islet_chain','wide_bay','coastal_lake','tidal_delta']
L,W,R=1,101,201


def build(k,v,pilot=False,fresh=False):
    scale=(1 if pilot else k//8)
    kind=(DRY+SEA)[k%8]
    marine=kind in SEA
    isolated=kind in ('wide_bay','islet_chain','tidal_delta')
    rng=random.Random(178429+k*907+(120000 if pilot else 0)+(731981 if fresh else 0))
    width=111+scale*16+2*rng.randint(1,6)
    height=81+scale*10+2*rng.randint(1,5)
    c=width//2;d=height//2
    start=(rng.randint(12,18),rng.randint(14,d-8))
    terrain=[W if isolated else L]*(width*height)

    def idx(x,y):return x+width*y
    def twin(x,y):return width-1-x,height-1-y
    def cell(x,y,what):
        if 0<=x<width and 0<=y<height:
            terrain[idx(x,y)]=terrain[idx(*twin(x,y))]=what
    def ellipse(x,y,a,b,what):
        for i in range(round(x-a),round(x+a)+1):
            for j in range(round(y-b),round(y+b)+1):
                if ((x-i)/a)**2+((y-j)/b)**2<=1:cell(i,j,what)
    def line(start,end,r,what):
        n=round(math.dist(start,end))
        for k in range(n+1):
            t=k/max(1,n)
            ellipse(round((1-t)*start[0]+t*end[0]),round((1-t)*start[1]+t*end[1]),r,r,what)
    wave=rng.uniform(0,6.28318)
    if kind=='split_ring':
        for i in range(160):
            angle=2*math.pi*i/160
            if abs(math.sin(angle+wave))<.19 or abs(math.cos(angle+wave))<.19:continue
            ellipse(c+width*.265*math.cos(angle),d+height*.307*math.sin(angle),2.5,2.5,R)
        ellipse(c,d,9,4,R)
    elif kind=='diagonal':
        for i in range(3):
            x=round((.20+.105*i)*width);y=round((.55-.08*i)*height)
            line((x-9,y+15),(x+10,y-8),3,R)
        line((c-14,8),(c+10,d-9),2.8,R)
        line((c-27,d+10),(c+27,d-10),3.6,L)
    elif kind=='three_passes':
        for j in range(height):
            x=c-12-round(math.sin(j*.23+wave)*4)
            if min(abs(j-y)for y in (12,d-3,height-17))>6:
                for i in range(x-5,x+6):cell(i,j,R)
        ellipse(c,d-16,4,6,R)
    elif kind=='outer_corridor':
        ellipse(c,d,c*.48,d*.58,R)
        for pos in [c*.71,c*.99]:
            line((pos,5),(pos+4,d-9),2.6,R)
        line((c-34,11),(c+34,11),5,L)
        line((c-17,d),(c+17,d),5,L)
    elif kind=='coastal_lake':
        ellipse(c,d,c*.63,d*.64,W)
        ellipse(c,d,8,6,L)
        line((start[0],13),(c+12,12),5,L)
        line((c-13,14),(c-16,d-4),5,L)
    elif kind=='islet_chain':
        ellipse(start[0]+6,start[1],21+scale,19,L)
        ellipse(16,height-15,14,13,L)
        for i in range(3):
            ellipse(c-13+i*13,round((.19+.31*i)*height),11,10+scale,L)
    elif kind=='tidal_delta':
        for x in range(c-10):
            buffer=math.sin(wave+x/7.2)*7
            for y in range(round(.48*height+buffer)):cell(x,y,L)
        ellipse(c,d,13,9,L)
        ellipse(19,height-16,16,14,L)
        ellipse(c+2,11,12,10,L)
    elif kind=='wide_bay':
        for y in range(height):
            for x in range(0,round(.24*width+7*math.sin(y*.17+wave))):cell(x,y,L)
        ellipse(c,d,13+scale,round(d*.57),L)
        ellipse(c-11,6,10,10,L)
    if not isolated:
        line(start,(start[0],9),5,L)
        line((start[0],9),(c+9,9),4,L)
        line((start[0],9),(start[0],height-9),4,L)
    ellipse(*start,13,13,L)
    if isolated:
        for y in range(height):
            for x in range(c-21,c-17):cell(x,y,W)
    connected={start};work=deque(connected)
    while work:
        x,y=work.popleft()
        for i,j in ((x-1,y),(x+1,y),(x,y-1),(x,y+1)):
            if 0<=i<width and 0<=j<height and terrain[idx(i,j)]==L and (i,j) not in connected:
                connected.add((i,j));work.append((i,j))
    if isolated==(twin(*start) in connected):raise ValueError((kind,k,'topology'))
    minerals=[]
    def propose(x,y):
        if not (4<=x<width-4 and 4<=y<height-4):return
        if any(terrain[idx(i,j)]!=L for i in range(x-2,x+3)for j in range(y-2,y+3)):return
        a=(x,y);b=twin(*a)
        if math.dist(a,b)<8 or any(math.dist(i,j)<7 for i in (a,b) for j in [*minerals,start,twin(*start)]):return
        if any(math.dist(i,(start[0]+3,start[1]+3))<5 for i in (a,b)):return
        minerals.extend((a,b))
    mgen=random.Random(239087+k*629+v*28571+(190042 if pilot else 0)+(645590 if fresh else 0))
    if v:propose(start[0]-3,start[1]+9)
    else:propose(start[0]+8,start[1]-5)
    if scale in (1,3):propose(start[0]-8,start[1])
    propose(c-4,d-2)
    if marine:propose(14,height-16)
    if scale==3:propose(start[0]+1,start[1]-10)
    for _ in range(3100):
        if len(minerals)>=2*(6+scale*2+(1 if v else 0)):break
        propose(mgen.randint(4,c-2),mgen.randint(4,height-5))
    if len(minerals)<8 or not any(e in connected for e in minerals):raise ValueError(('minerals',kind,k))
    units=[0]*len(terrain);items=units.copy()
    for i in minerals:items[idx(*i)]=305
    bx,by=start[0]+3,start[1]+3
    units[idx(*start)]=407;units[idx(bx,by)]=402
    units[idx(*twin(*start))]=506 if v else 452
    units[idx(*twin(bx,by))]=501 if v else 447
    if v:
        terrain,items,units=([data[idx(i,j)]for i in range(width)for j in reversed(range(height))]for data in (terrain,items,units))
        width,height=height,width
    root=ET.Element('map',orientation='orthogonal',version='1.0',width=str(width),height=str(height),
                        tilewidth='20',tileheight='20',renderorder='right-down')
    for base,sheet in [(1,'terrain/Sand'),(101,'terrain/Water'),(201,'terrain/Lava'),(301,'misc'),(401,'units')]:
        ET.SubElement(root,'tileset',firstgid=str(base),source=sheet+'.tsx')
    for key,data in [('Ground',terrain),('Items',items),('Units',units)]:
        layer=ET.SubElement(root,'layer',name=key,width=str(width),height=str(height))
        raw=struct.pack('<'+'I'*len(data),*data)
        ET.SubElement(layer,'data',encoding='base64',compression='zlib').text=base64.b64encode(zlib.compress(raw,9)).decode('ascii')
    tag=ET.SubElement(ET.SubElement(root,'objectgroup',name='Triggers',visible='0'),'object',id='1',name='map_info',
                       x='20',y='20',width='90',height='30')
    ET.SubElement(ET.SubElement(tag,'properties'),'property',name='type',value='skirmish')
    key=9000 if fresh else 8300 if pilot else 8000
    path=FOLDER/f'Civic_{key+k}_{v}.tmx'
    xml=ET.tostring(root,encoding='utf8',xml_declaration=True)
    if not path.exists():path.write_bytes(xml)
    if path.read_bytes()!=xml:raise ValueError('layout name collision')
    return dict(id=key+k*2+v,name=path.name,sha=sha(path),family=key+k,style=kind,variant=v,seat=3 if v else 1,
                width=width,height=height,split='town_pilot' if pilot else 'district',mines=len(minerals),
                terrain='water' if marine else 'land',islands=isolated,base_mines=sum(x in connected for x in minerals))


def prepare():
    layouts=[build(k,j,preview)for preview in (False,True) for k in range(8 if preview else 32) for j in (0,1)]
    assert len(set(r['sha']for r in layouts))==len(layouts)==80
    if MANIFEST.exists() and arena.read(MANIFEST)!=layouts:raise ValueError('new map series required')
    if not MANIFEST.exists():arena.write(MANIFEST,layouts)
    print(sha(MANIFEST),Counter(s['style'] for s in layouts))


if __name__=='__main__':prepare()
