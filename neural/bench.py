"""Throughput of the pinned classic JVM across the same 30 short fixtures."""
from concurrent.futures import ThreadPoolExecutor
from functools import partial
from pathlib import Path
import statistics
import time
from unittest.mock import patch

import arena
import tide_benchmark as b
from .league import PROBE


def run(root,pair):
    i,side=pair
    seats=['crimson-ii',b.BASE]
    if side:
        seats.reverse()
    spec=arena.spec('maps/skirmish/'+b.MAPS[i],*seats,seed=19273,seconds=180,income=2.5)
    r=arena.run_match(spec,(root/f'case-{i:02d}-{side}').resolve())
    return [i,side,r['status'],r.get('ticks',0),r.get('wall_seconds',0)]


def main():
    root=Path("runs/neural-p0")
    root.mkdir(parents=True,exist_ok=False)
    jobs=[(i,s) for i in PROBE for s in (0,1)]
    native=arena.launch_arguments

    def launch(d,**kw):
        a=native(d,**kw)
        return a[:1]+['-XX:ActiveProcessorCount=3','-XX:+UseSerialGC']+a[1:]

    summary=[]
    with patch.object(arena,'launch_arguments',launch):
        for n in [1,2,4,6]:
            begin=time.perf_counter()
            with ThreadPoolExecutor(n) as ex:
                rows=list(ex.map(partial(run,root/str(n)),jobs))
            elapsed=time.perf_counter()-begin
            result=dict(workers=n,games=len(rows),failures=sum(a[2]!='valid' for a in rows),
                        elapsed=elapsed,sim_speed=sum(a[3] for a in rows)/60/elapsed,
                        median=statistics.median(a[4] for a in rows))
            print(result,flush=True)
            summary.append(dict(**result,records=rows))
            arena.write(root/'summary.json',summary)
            if result['failures']:
                break


if __name__=='__main__':
    main()
