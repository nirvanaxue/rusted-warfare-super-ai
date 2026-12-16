"""New paired 1v1 fixtures. No variants of a previous test file. Local RWX tilesets only."""
import math
import random
import struct
import base64
import zlib
import xml.etree.ElementTree as ET
from collections import deque
from pathlib import Path
from ..layouts import FOLDER
from ..league import arena,sha

MANIFEST=Path(__file__).with_name('worlds.json')
SEA=('narrows','second_coast','ocean_ring','shelf','ford','atoll')
LAND=('terraces','two_gaps','open_plain','ridgeline')
L,W,B=1,101,201


def generate(k,var,preview=False,inland=False):
    style=(SEA+LAND)[k%10]
    island=style in ('narrows','ocean_ring','shelf','atoll')
    water=style in SEA
    size=k//10
    if inland and (preview or water):raise ValueError('Use new inland fixtures alone')
    rng=random.Random(7271831+k*131+(200000 if preview else 0)+(1733549 if inland else 0))
    w=99+15*size+2*rng.randint(0,6)
    h=79+11*size+2*rng.randint(0,9)
    c=w//2;d=h//2
    cells=[L]*(w*h)
    def index(x,y):return x+y*w
    def twin(x,y):return w-1-x,h-1-y
    def set_terrain(x,y,v):
        if 0<=x<w and 0<=y<h:cells[index(x,y)]=cells[index(*twin(x,y))]=v
    def disk(x,y,rx,ry,v):
        for i in range(max(0,int(x-rx)),min(w,int(x+rx)+1)):
            for j in range(max(0,int(y-ry)),min(h,int(y+ry)+1)):
                if ((i-x)/rx)**2+((j-y)/ry)**2<=1:set_terrain(i,j,v)
    def trail(a,b,r,v):
        dist=max(1,int(math.dist(a,b)))
        for z in range(dist+1):
            f=z/dist
            disk(round(f*a[0]+(1-f)*b[0]),round(f*a[1]+(1-f)*b[1]),r,r,v)
    start=(rng.randint(11,18),rng.randint(13,d-6))
    inner=(c,d)
    angle=rng.uniform(0,6.28)
    if style in ('narrows','ford'):
        for y in range(h):
            xmid=c+round(7*math.sin(angle+y*.11))
            gap=8+size*2+round(4*math.sin(y*.19))
            for x in range(xmid-gap,xmid+gap):set_terrain(x,y,W)
        if style=='ford':
            gate=rng.randint(17,d-8)
            trail((c-31,gate),(c+31,gate+5),4+size%2,L)
            if size%2:trail((c-31,d),(c+31,d),3,L)
        else:
            disk(c,d,4+size,6,L)
    elif style=='second_coast':
        for y in range(h):
            run=round(w*.32+6*math.sin(angle+y*.09))
            for x in range(0,run):
                if y>d+5:set_terrain(x,y,W)
        disk(c,d,19+2*size,15+size,W)
        trail((start[0],d+12),(c,d),7,W)
        trail(start,(c,8),5,L)
        trail((c,8),(w-7,11),5,L)
        trail((w-7,11),(w-7,h-10),5,L)
    elif style in ('ocean_ring','atoll','shelf'):
        cells[:]=[W]*len(cells)
        if style=='ocean_ring':
            disk(start[0]+5,start[1]+3,19+size,18,L)
            disk(c,d,12,12,L)
            disk(start[0],h-17,12+size,11,L)
            disk(c,10,12,7,L)
        elif style=='atoll':
            disk(start[0]+6,start[1]+1,20,14,L)
            disk(start[0]+5,h-17,15,9,L)
            for i in range(4+size):
                theta=i*math.pi/(4+size)
                disk(c+math.sin(theta)*w*.19,d+math.cos(theta)*h*.26,8,8,L)
        else:
            for x in range(c-16):
                top=d+int(13*math.cos(x/9+angle))
                for y in range(top):set_terrain(x,y,L)
            disk(c,d,8,16,L)
            disk(start[0]+3,h-13,15,9,L)
            disk(c,8,7,6,L)
    elif style=='terraces':
        for x in range(20,c,15):
            gate=rng.randint(10,h-11)
            for y in range(2,h-2):
                if abs(y-gate)>7 and abs(y-d)>5:disk(x,y,2,2,B)
    elif style=='two_gaps':
        for y in range(h):
            if abs(y-int(h*.25))>6 and abs(y-d)>4 and abs(y-int(h*.75))>6:
                disk(c+math.sin(y*.17)*4,y,4,2,B)
        disk(c-22,d,8,10+size,B)
    elif style=='ridgeline':
        for i in range(4+size):
            x=rng.randint(20,c-3)
            y=rng.randint(10,h-12)
            trail((x,y),(x+12,y+7),3,B)
    else:
        for i in range(3+size):
            disk(rng.randint(20,c-3),rng.randint(9,h-9),3+i%3,3+i%2,B)
    if not water:
        trail(start,(c-10,d),4,L)
        trail((c-12,d),(c+12,d),4,L)
    disk(*start,13,13,L)
    if style=='atoll':
        for x in range(c-2,c+3):
            for y in range(h):cells[index(x,y)]=W
    home={start}
    queue=deque(home)
    while queue:
        x,y=queue.popleft()
        for a,b in [(x-1,y),(x+1,y),(x,y-1),(x,y+1)]:
            if 0<=a<w and 0<=b<h and cells[index(a,b)]==L and (a,b) not in home:
                home.add((a,b));queue.append((a,b))
    assert (twin(*start) not in home)==island,(k,style,w,h,start)
    minerals=[]
    def add(x,y):
        if not (4<=x<w-4 and 4<=y<h-4):return False
        if any(cells[index(x+i,y+j)]!=L for i in range(-2,3) for j in range(-2,3)):return False
        a=(x,y);b=twin(*a)
        if math.dist(a,b)<7 or any(math.dist(q,e)<7 for q in [a,b] for e in [*minerals,start,twin(*start)]):return False
        minerals.extend((a,b))
        return True
    gen=random.Random(525189+k*317+var*20031+int(preview)*132+int(inland)*953341)
    if var:add(start[0]+1,start[1]+10)
    else:add(start[0]+8,start[1]-3)
    if not size%2:add(start[0]-8,start[1])
    if island:
        add(c,d-4)
        add(start[0]+3,h-16)
    if style=='ford':add(c,gate+3)
    for _ in range(5000):
        if len(minerals)>=2*(6+2*size+var):break
        add(gen.randint(4,c),gen.randint(4,h-5))
    assert len(minerals)>=8 and any(q in home for q in minerals)
    seat=1 if var==0 else 3
    items=[0]*len(cells);units=items.copy()
    for spot in minerals:items[index(*spot)]=305
    units[index(*start)]=407;units[index(*twin(*start))]=452 if seat==1 else 506
    bx,by=start[0]+3,start[1]+3
    units[index(bx,by)]=402;units[index(*twin(bx,by))]=447 if seat==1 else 501
    if var:
        cells,items,units=([a[index(x,y)]for x in range(w)for y in reversed(range(h))]for a in (cells,items,units))
        w,h=h,w
    root=ET.Element('map',version='1.0',orientation='orthogonal',width=str(w),height=str(h),
                    tilewidth='20',tileheight='20',renderorder='right-down')
    for firstgid,ts in [(1,'terrain/Sand'),(101,'terrain/Water'),(201,'terrain/Lava'),(301,'misc'),(401,'units')]:
        ET.SubElement(root,'tileset',firstgid=str(firstgid),source=ts+'.tsx')
    for title,arr in [('Ground',cells),('Items',items),('Units',units)]:
        layer=ET.SubElement(root,'layer',name=title,width=str(w),height=str(h))
        raw=struct.pack('<'+'I'*len(arr),*arr)
        ET.SubElement(layer,'data',encoding='base64',compression='zlib').text=base64.b64encode(zlib.compress(raw,9)).decode()
    attr=ET.SubElement(ET.SubElement(root,'objectgroup',name='Triggers',visible='0'),'object',
                       id='1',name='map_info',x='20',y='20',width='90',height='30')
    ET.SubElement(ET.SubElement(attr,'properties'),'property',name='type',value='skirmish')
    code=6000 if inland else 5000 if preview else 4000
    name=f'Tidal_{code+k:04d}_v{var}.tmx'
    file=FOLDER/name
    payload=ET.tostring(root,encoding='utf-8',xml_declaration=True)
    if file.exists() and file.read_bytes()!=payload:raise ValueError('layout collision')
    if not file.exists():file.write_bytes(payload)
    return dict(id=code+2*k+var,family=code+k,name=name,style=style,seat=seat,variant=var,
                split='tryout' if preview else 'blind_sea' if water else 'blind_land',
                connected=not island,mines=len(minerals),home_mines=sum(q in home for q in minerals),
                width=w,height=h,water=round(cells.count(W)/len(cells),4),sha=sha(file))


def create():
    maps=[generate(k,v)for k in range(40)for v in (0,1)]
    maps.extend(generate(k,v,True)for k in range(10)for v in (0,1))
    if len({r['sha'] for r in maps})!=100:raise ValueError('duplicate')
    if MANIFEST.exists() and arena.read(MANIFEST)!=maps:raise ValueError('manifest changed')
    if not MANIFEST.exists():arena.write(MANIFEST,maps)
    print(sha(MANIFEST))


if __name__=='__main__':create()
