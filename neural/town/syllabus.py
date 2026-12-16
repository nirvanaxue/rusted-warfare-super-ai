"""Build a private opponent script. Only the demonstrator can load it. No binary enters a release."""
from pathlib import Path
from .human import kind,actions,snapshot,verify,center,LOCAL,NAMES
from ..field import sha,arena
from collections import Counter
from math import dist

def write(name):
    verify(name)
    frames=snapshot(name)
    h,e=map(center,frames[0]['teams'])
    # Use only the player's own construction orders, grouped and coarsened to whole seconds.
    slots=[];used=set()
    for r in actions(name):
        unit=r.get('build_type','')
        if r['team']!=0 or not (kind(unit)>=0 or 'extractor' in unit):continue
        role=-2 if 'extractor' in unit else kind(unit)
        q=r['waypoint'];key=(role,*q)
        if key in used:continue
        used.add(key)
        slots.append((r['tick']//60,role,int(q[0]),int(q[1]),unit))
    out=LOCAL/name/'lesson.dat'
    with out.open('w',encoding='ascii',newline='\n') as f:
        print(int(h[0]),int(h[1]),int(e[0]),int(e[1]),1 if name=='shore' else 0,file=f)
        for row in slots:print(*row,file=f)
    print(name,len(slots),Counter(row[1] for row in slots),sha(out))


if __name__=='__main__':
    for n in NAMES:write(n)
