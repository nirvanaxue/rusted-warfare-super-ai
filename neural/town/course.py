"""Development only. Recreate positions and assets. Work queues, fog history and prior AI memory are not restored."""
import argparse
from pathlib import Path
from .. import field
from ..field import ARENA,arena,sha,RELEASE20
from .human import LOCAL
from .freeze import DEST


def arrange(jobs,args):
    configs=[]
    if not args.build.startswith('town_'):raise ValueError('Need fixtures')
    game=args.course
    receipt=arena.read(DEST/game/'receipt.json')
    for sec in args.points:
        file=DEST/game/f'private-{sec*60}.txt'
        if sha(file)!=receipt['frames'][str(sec)]:raise ValueError('Replay snapshot changed')
        name='stage'+str(sec)
        args.model.append(name+'='+str(file))
        raw=file.read_text('utf8').splitlines()
        frame,x,y=raw[0].split()
        if frame!=str(sec*60):raise ValueError('clock')
        for row in jobs:
            if row['side']!=1:continue
            spec=dict(row['match'],role_fixture='recorded-stage',seed=123700+sec)
            configs.append(dict(row,stage=sec,input=name,split='recreated',match=spec,
                              initial=[float(x),float(y)],entities=len(raw)-1))
    return configs


def main():
    p=argparse.ArgumentParser()
    p.add_argument('name')
    p.add_argument('course',choices=['shore','big'])
    p.add_argument('build')
    p.add_argument('points')
    p.add_argument('variants')
    p.add_argument('--workers',type=int,default=3)
    p.add_argument('--seconds',type=int,default=900)
    p.add_argument('--opponent',choices=['v020','lesson'],default='lesson')
    p.add_argument('--resume',action='store_true')
    a=p.parse_args()
    q=arena.read(ARENA/'sea_local_candidate.json')
    models=[k+'='+str(ARENA/'weights'/v) for k,v in q['files'].items()]
    if a.opponent=='lesson':models.append('lesson='+str(LOCAL/a.course/'lesson.dat'))
    if 'seaTutor' in a.variants:models.append('urban='+str(ARENA/'weights/town_layout1/plot.bin'))
    opts=argparse.Namespace(**vars(a),maps='23' if a.course=='shore' else '1',base='v111',against=a.opponent,
                           arms=','.join(RELEASE20+(v if v!='base' else '') for v in a.variants.split(',')),seeds='7391',
                           clock=900,income=2.5,model=models,league=False,seats='1',credits=4000)
    opts.points=[int(s) for s in a.points.split(',')]
    field.launch(opts)


if __name__=='__main__':main()
