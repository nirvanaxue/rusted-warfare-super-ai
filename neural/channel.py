"""Developer checks on the previously observed ford layouts, including controls. Not part of any gate."""
from unittest.mock import patch
from argparse import Namespace
from . import field
from .fieldstats import ARENA,arena,tag,load_batch
from .sea_gate import LOCK
from .tidework import worlds
from .maritime import audit


def run():
    file=ARENA/'sea_fords.json'
    maps=[r for r in arena.read(worlds.MANIFEST) if r['split']=='blind_sea' and r['style']=='ford']
    if len(maps)!=8:raise ValueError('missing fords')
    if file.exists():raise ValueError('already exists')
    arena.write(file,maps)
    protocol=arena.read(LOCK)
    a=protocol['arm']
    models=[k+'='+str(ARENA/'weights'/v) for k,v in protocol['files'].items()]
    name='sea_channel_test'
    opts=Namespace(name=name,build='sea_channel',maps='blind_sea',base='v111',against='v111,v110',
        seconds=3600,clock=900,workers=3,arms=a+','+a+'+seaChannel',model=models,
        income=2.5,seeds=str(protocol['base_seed']),league=False,seats='1',resume=False)
    with patch.object(worlds,'MANIFEST',file):field.launch(opts)
    prior={tag(r):r for r in load_batch('sea_confirm')[1] if r['arm']==a}
    _,rows=load_batch(name)
    if len(rows)!=64 or any(not r['verified'] for r in rows):raise ValueError('unverified')
    if any(prior[tag(r)]['command_sha']!=r['command_sha'] for r in rows if r['arm']==a):
        raise ValueError('Changed control')
    audit(name)


if __name__=='__main__':run()
