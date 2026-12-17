"""Self-generated symmetric duel maps. Connectivity and mineral placement verified before the simulator starts.
Each field family shares topography between seat and orientation variants. No stock map is copied.
"""
from __future__ import annotations
from collections import deque,Counter
from math import sin,cos,dist,pi
from xml.etree import ElementTree as ET
from pathlib import Path
import random,struct,zlib,base64,argparse
from ..field import ARENA,arena,sha
from ..layouts import FOLDER
from ..town.worlds import MANIFEST

L,W,R=1,101,201
LAND=('ridge','open','honeycomb','gulch','fortress','spiral')
SEA=('harbor','shoals','inland_sea','causeways')
DEV=('canyon','winding','twin_mesas','bays')
NAMES=dict(practice=(12600,DEV*2),evaluation=(13800,(LAND+SEA)*2),reserve=(15500,(LAND+SEA)))

def generate(split,k,v):
    key,table=NAMES[split]
    kind=table[k]
    ocean=kind in SEA or kind=='bays'
    divided=kind in ('shoals','harbor','bays')
    seed=(k+3)*526333+key*913
    rng=random.Random(seed)
    wide=k>=len(table)//2
    a=round((154 if not wide else 181)+rng.randint(-10,8))
    b=round((99 if not wide else 124)+rng.randint(-7,8))
    if ocean:a-=14
    w,h=a|1,b|1
    l,wave=rng.randint(12,19),rng.random()*pi*2
    origin=(l,rng.randint(14,h//2-8))
    c,d=w//2,h//2
    field=[W if divided else L]*(w*h)
    def idx(x,y):return x+y*w
    def twin(x,y):return w-1-x,h-1-y
    def mark(x,y,z):
        if 0<=x<w and 0<=y<h:field[idx(x,y)]=field[idx(*twin(x,y))]=z
    def ellipse(x,y,rx,ry,z):
        for i in range(round(x-rx),round(x+rx+1)):
            for j in range(round(y-ry),round(y+ry+1)):
                if ((i-x)/rx)**2+((j-y)/ry)**2<=1:mark(i,j,z)
    def span(x1,y1,x2,y2,thick,z):
        steps=round(dist((x1,y1),(x2,y2)))or 1
        for n in range(steps+1):
            t=n/steps
            ellipse(x1+(x2-x1)*t,y1+(y2-y1)*t,thick,thick,z)
    if kind=='canyon':
        ellipse(c-15,d,16,d*.76,R)
        span(c-19,d*.39,c+8,d,4,L)
        ellipse(c,d,11,19,L)
    if kind=='winding':
        for j in range(1,4):
            x=round(c*(.25+j*.185))
            span(x,6 if j%2 else d+7,x+11,d-7 if j%2 else h-6,4,R)
    if kind=='twin_mesas':
        ellipse(c-25,d+14,18,19,R)
        ellipse(c+19,d+30,12,6,R)
        ellipse(c-19,d-4,3,18,R)
    if kind=='ridge':
        for i in range(c):
            y=round(d+15*sin(i/15+wave))
            if min(abs(i-j) for j in (l,c//2,c))>7:ellipse(i,y,3,5,R)
        ellipse(c,d-21,7,11,R)
    if kind=='open':
        for _ in range(13):
            ellipse(rng.randint(10,c-2),rng.randint(6,h-6),rng.randint(3,6),rng.randint(3,8),R)
        span(*origin,*twin(*origin),9,L)
    if kind=='honeycomb':
        for x in range(24,c+1,24):
            for y in range(6+(x//24)%2*10,h,22):ellipse(x,y,6+rng.random()*3,6,R)
    if kind=='gulch':
        for y in range(h):
            t=round(c-15+8*cos(y/15+wave))
            if abs(y-d)>6 and abs(y-h//4)>6:ellipse(t,y,5,2,R)
        ellipse(c,d,8,8,L)
    if kind=='fortress':
        x,y=origin
        span(x+21,0,x+21,y+21,4,R)
        span(x+21,y+21,x-3,y+21,4,R)
        span(x+21,y-3,x+21,y+6,6,L)
        ellipse(c,d,15,13,R)
    if kind=='spiral':
        for i in range(220):
            t=i*.018
            ellipse(c+(19+7*t)*cos(t+wave),d+(11+5*t)*sin(t+wave),3.8,3.8,R)
        span(c-19,d-10,c+14,d+12,6,L)
    if divided:
        for y in range(h):
            stop=round(.21*w+5*sin(wave+.12*y))
            for x in range(stop):mark(x,y,L)
        if kind=='harbor':
            ellipse(c-12,d-26,13,21,L)
            ellipse(l+10,h-17,27,13,L)
        if kind=='shoals':
            for i in range(4):
                ellipse(c-11+i%2*15,13+i*22,10,8,L)
            ellipse(c+10,h*.3,17,7,L)
        if kind=='bays':
            ellipse(c,d,12,22,L)
            ellipse(c-7,6,12,9,L)
        for y in range(h):
            for x in range(c-28,c-23):mark(x,y,W)
    if kind=='causeways':
        ellipse(c,d,c*.48,h*.69,W)
        span(c-40,d-12,c+40,d+12,5,L)
        ellipse(c,d,10,9,L)
    if kind=='inland_sea':
        ellipse(c,d,.49*c,.64*d,W)
        ellipse(c-12,d+5,14,9,L)
        ellipse(c-22,d-16,7,10,L)
    ellipse(*origin,14,14,L)
    if not divided:
        span(l,origin[1],l,h-6,4,L)
        span(l,h-6,c+22,h-6,4,L)
        span(l,origin[1],l,6,4,L)
    # Traversal on an eroded grid accounts for a nonzero unit footprint.
    def reach(radius):
        start=origin;access={start};queue=deque(access)
        while queue:
            i,j=queue.popleft()
            for x,y in ((i+1,j),(i-1,j),(i,j+1),(i,j-1)):
                if (x,y) in access or not (radius<=x<w-radius and radius<=y<h-radius):continue
                if all(field[idx(x+dx,y+dy)]==L for dx,dy in ((0,0),(-radius,0),(radius,0),(0,-radius),(0,radius))):
                    access.add((x,y));queue.append((x,y))
        return access
    connected=reach(1)
    if divided==(twin(*origin) in connected):raise ValueError((kind,'base connectivity'))
    mines=[]
    builder=(origin[0]+3,origin[1]+3)
    def add(x,y):
        if not(4<=x<w-4 and 4<=y<h-4):return
        if any(field[idx(i,j)]!=L for i in range(x-2,x+3) for j in range(y-2,y+3)):return
        b=twin(x,y)
        if dist((x,y),b)<9:return
        if not divided and (x,y) not in connected:return
        if any(dist(p,r)<7 for p in ((x,y),b)for r in (origin,twin(*origin),*mines)):return
        if any(dist(p,builder)<5 for p in ((x,y),b)):return
        mines.extend([(x,y),b])
    r=random.Random(seed+v*7873+11324)
    add(l+9,origin[1]-4)
    add(l-7,origin[1]+5)
    if wide:add(l-3,origin[1]-10)
    if kind in ('shoals','harbor','bays'):add(c-9,d-24);add(c-9,d+2)
    add(c-6,d)
    for _ in range(2400):
        if len(mines)>=2*(7+int(wide)*3+v):break
        add(r.randint(4,c),r.randint(4,h-5))
    if len(mines)<12 or sum(q in connected for q in mines)<2:raise ValueError((kind,'ore'))
    units=[0]*len(field);items=units.copy()
    for q in mines:items[idx(*q)]=305
    for q,j in [(origin,407),(builder,402),(twin(*origin),506 if v else 452),(twin(*builder),501 if v else 447)]:
        units[idx(*q)]=j
    if v:
        field,items,units=([data[idx(i,j)] for i in range(w)for j in reversed(range(h))] for data in (field,items,units))
        w,h=h,w
    root=ET.Element('map',orientation='orthogonal',version='1.0',width=str(w),height=str(h),
                    tilewidth='20',tileheight='20',renderorder='right-down')
    for start,sheet in [(1,'terrain/Sand'),(101,'terrain/Water'),(201,'terrain/Lava'),(301,'misc'),(401,'units')]:
        ET.SubElement(root,'tileset',firstgid=str(start),source=sheet+'.tsx')
    for typ,layer in [('Ground',field),('Items',items),('Units',units)]:
        elem=ET.SubElement(root,'layer',name=typ,width=str(w),height=str(h))
        raw=struct.pack('<'+'I'*len(layer),*layer)
        ET.SubElement(elem,'data',encoding='base64',compression='zlib').text=base64.b64encode(zlib.compress(raw,9)).decode('ascii')
    prop=ET.SubElement(ET.SubElement(root,'objectgroup',name='Triggers',visible='0'),'object',id='1',name='map_info',
                       x='20',y='20',width='90',height='30')
    ET.SubElement(ET.SubElement(prop,'properties'),'property',name='type',value='skirmish')
    dest=FOLDER/f'Relief_{key+k}_{v}.tmx'
    content=ET.tostring(root,encoding='utf8',xml_declaration=True)
    if not dest.exists():dest.write_bytes(content)
    if dest.read_bytes()!=content:raise ValueError('terrain collision')
    return dict(id=key+k*2+v,name=dest.name,sha=sha(dest),family=key+k,style=kind,variant=v,seat=3 if v else 1,
                width=w,height=h,split='district',mines=len(mines),terrain='water' if ocean else 'land',islands=divided,
                base_mines=sum(q in connected for q in mines))

def write(name,rows):
    path=ARENA/('x_'+name+'.json')
    if path.exists() and arena.read(path)!=rows:raise ValueError('registered layout changed')
    if not path.exists():arena.write(path,rows)

def run():
    known=arena.read(MANIFEST)+arena.read(ARENA/'town_second_maps.json')
    for name,(_,table) in NAMES.items():
        rows=[generate(name,k,v)for k in range(len(table)) for v in (0,1)]
        if len(set(q['sha']for q in known+rows))!=len(known+rows):raise ValueError('duplicate')
        write(name,rows)
        known.extend(rows)
        print(name,Counter(q['terrain'] for q in rows),min(q['base_mines']for q in rows))
if __name__=='__main__':run()
