"""An explicit second assessment. The first comparison is retained unchanged."""
from __future__ import annotations
from . import worlds,gate
from ..field import ARENA,sha,b,arena,build
from pathlib import Path
import shutil

def restore_initial(out):
    first=ARENA/'build/town_roomX15/sources'
    for f in first.glob('*.java'):
        shutil.copyfile(f,out/f.name)

def register():
    protocol=arena.read(ARENA/'x_protocol_final.json')
    if not (ARENA/'town_x_final/evaluation.json').exists():raise ValueError('retain prior result')
    dest=ARENA/'build/town_roomX16'
    if not dest.exists():build('town_roomX16')
    layout='update'
    # New instances of the ten families. No claim of unseen generator styles.
    table=worlds.LAND+worlds.SEA+('open','ridge')
    worlds.NAMES[layout]=(18000,table)
    rows=[worlds.generate(layout,k,v)for k in range(len(table))for v in (0,1)]
    used=set(s['sha']for name in ['practice','evaluation','reserve']for s in arena.read(ARENA/('x_'+name+'.json')))
    if len(set(v['sha']for v in rows)-used)!=len(rows):raise ValueError('overlap')
    worlds.write(layout,rows)
    reg=gate.lock('update','16',protocol['arm'],layout,'v021,v111',248176,2.5,3600)
    print(reg['terrain'])
if __name__=='__main__':
    register()
    gate.schedule('update',10)
    gate.evaluate('update')
