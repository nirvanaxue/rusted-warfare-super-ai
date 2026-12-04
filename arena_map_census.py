"""Measure native starting geometry only. No bot performance or outcome labels are read."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import json
import re

import arena

MAPS = [
    "maps/skirmish/[p4]Ice Lake (4p) [by hxyy].tmx",
    "maps/skirmish/[p4]Island freeze (4p) [by hxyy].tmx",
    "maps/skirmish/[p4]Islands (4p).tmx",
    "maps/skirmish/[p4]Magma Island (4p).tmx",
    "maps/skirmish/[p8]Coastline (8p) [by hxyy].tmx",
    "maps/skirmish/[p8]Many Islands (8p).tmx",
    "maps/skirmish/[p8]Random Islands (8p).tmx",
]
REGRESSION_MAPS = [
    "maps/skirmish/[p2]Hills_(2p)_[By Tstis & KPSS].tmx",
    "maps/skirmish/[p2]Fire Bridge (2p) [by uber].tmx",
    "maps/skirmish/[p2]Two_cold_sides (2p).tmx",
    "maps/skirmish/[p2]Dire_Straight (2p) [by uber].tmx",
    "maps/skirmish/[p2]Lake (2p).tmx",
]
PATTERN = re.compile(r"RWAI_MOBILITY team=(\d+) land=(\d+) hover=(\d+) sites=(\d+) prefer=(\w+)")


def measure(root, idx, name):
    work=root/f"map-{idx:02}"
    # Duration is just long enough to invoke onStart. Never adjudicate this probe.
    spec=arena.spec(name,"arena-amphibious","arena-amphibious",1231,2,wall_seconds=25)
    arena.run_match(spec,work)
    f=work/"engine.log"
    markers=[]
    if f.is_file():
        for m in PATTERN.finditer(f.read_text(errors="replace")):
            markers.append({"side":int(m[1]),"land":int(m[2]),"hover":int(m[3]),
                            "sites":int(m[4]),"flag":m[5]=="true"})
    return {"map":name,"markers":markers}


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--family",choices=("fresh","regression"),default="fresh")
    a=p.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_-]+",a.run):p.error("unsafe run name")
    out=(arena.RUNS/a.run).resolve()
    out.mkdir(parents=True,exist_ok=False)
    with arena.coordinator_lock(arena.ROOT/".local"):
        with ThreadPoolExecutor(max_workers=3) as pool:
            maps=REGRESSION_MAPS if a.family=="regression" else MAPS
            rows=list(pool.map(lambda row:measure(out,*row),enumerate(maps)))
        report={"not_a_match_result":True,"family":a.family,"seed":1231,"seconds":2,"engine":arena.engine_fingerprint(),
                "maps":rows}
        arena.write(out/"census.json",report)
    print(json.dumps(report,ensure_ascii=False,indent=2))
