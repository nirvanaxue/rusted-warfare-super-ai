"""Offline ten-second replay checks for the three development cases. Never consumed by training."""
from concurrent.futures import ThreadPoolExecutor
from argparse import ArgumentParser
from .causal import data
from .league import arena,ROOT,sha
import re


def trace(item):
    r,j,d,g=item
    side=r['side']
    if sha(d/'replays/match.replay')!=r['replay_sha']: raise ValueError('Replay changed')
    f=d/'replay-trace.json'
    if not f.exists() and not arena.verify_replay(d,arena.read(d/'result.json'),trace=True):
        raise ValueError('Invalid replay')
    log=(d/'replay-trace.log').read_text('utf8',errors='replace')
    if ('RWAI_REPLAY_OK' not in log or "checksums don't match" in log
            or 'This replay might be out of sync' in log):raise ValueError('Invalid trace')
    rows=arena.read(f)
    def snapshot(t):
        a=next(team for team in t['teams'] if team['side']==side)
        counts=a['units']
        return dict(tick=t['tick'],cash=a['credits'],visible=a['visible_enemy_units'],
                    workers=counts.get('builder',0),power=a['strength_credits'],
                    mines=sum(n for k,n in counts.items() if 'extractor' in k.lower()),
                    dock=counts.get('seaFactory',0),ship=counts.get('battleShip',0),
                    engineer=counts.get('combatEngineer',0),idle=a['idle_combat'])
    states=list(map(snapshot,rows))
    def first(k,count=1):
        return next((e['tick']//60 for e in states if e[k]>=count),None)
    txt=(d/'engine.log').read_text('utf8',errors='replace')
    def command(pattern):
        match=re.search(pattern,txt)
        return round(int(match[1])/60,1) if match else None
    result=dict(map=r['map'],side=side,index=r['index'],outcome=r['outcome'],seconds=r['ticks']/60,
                contact=first('visible'),one=first('mines'),two=first('mines',2),engineer=first('engineer'),
                dock_order=command(rf'TIDE_DOCK team={side} tick=(\d+) '),dock_seen=first('dock'),
                battleship_order=command(rf'CRIMSON_TRAIN team={side} tick=(\d+) type=battleShip '),
                battleship_seen=first('ship'),milestones={s:e for s in [120,240,360] for e in states if e['tick']==s*60})
    return result


if __name__=='__main__':
    p=ArgumentParser()
    p.add_argument('names',nargs='+')
    args=p.parse_args()
    for name in args.names:
        jobs=[e for e in data(name) if e[0]['map'] in (12,20,23) and e[0]['replay_ok']]
        with ThreadPoolExecutor(3) as ex: rows=list(ex.map(trace,jobs))
        arena.write(ROOT/name/'diagnosis.json',rows)
        for r in rows:
            print(name,r['map'],r['side'],r['outcome'],[m['mines'] for m in r['milestones'].values()],
                  r['dock_order'],r['dock_seen'],r['battleship_order'],r['battleship_seen'])
