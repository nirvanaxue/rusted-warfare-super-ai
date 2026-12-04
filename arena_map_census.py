"""Measure native starting geometry only. No bot performance or outcome labels are read."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
import json
import re
import time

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
BRIDGE_MAPS = [
    "maps/skirmish/[z;p10]Many Islands Large (10p).tmx",
    "maps/skirmish/[z;p10]Two_Large_Islands_(10p).tmx",
    "maps/skirmish/[p8]Many Islands (8p).tmx",
    "maps/skirmish/[p8]Random Islands (8p).tmx",
    "maps/skirmish/[z;p10]Crossing Large (10p).tmx",
]

PATTERN = re.compile(r"RWAI_MOBILITY team=(\d+) land=(\d+) hover=(\d+) sites=(\d+) prefer=(\w+)")


def measure(root, idx, name, deadline=None):
    budget=min(25,deadline-time.time()) if deadline is not None else 25
    if budget<=2:
        return {"map":name,"markers":[],"not_started":"project cutoff"}
    work=root/f"map-{idx:02}"
    # Duration is just long enough to invoke onStart. Never adjudicate this probe.
    spec=arena.spec(name,"arena-amphibious","arena-amphibious",1231,2,wall_seconds=budget)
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
    p.add_argument("--family",choices=("fresh","regression","bridge"),default="fresh")
    p.add_argument("--deadline")
    a=p.parse_args()
    deadline=None
    if a.deadline:
        try:
            parsed=datetime.fromisoformat(a.deadline.replace("Z","+00:00"))
            if parsed.utcoffset() is None or parsed.timestamp()<=time.time():
                raise ValueError()
            deadline=parsed.timestamp()
        except ValueError:
            p.error("a live explicit-zone cutoff is required")
    if not re.fullmatch(r"[A-Za-z0-9_-]+",a.run):p.error("unsafe run name")
    out=(arena.RUNS/a.run).resolve()
    out.mkdir(parents=True,exist_ok=False)
    with arena.coordinator_lock(arena.ROOT/".local"):
        with ThreadPoolExecutor(max_workers=3) as pool:
            maps={"fresh":MAPS,"regression":REGRESSION_MAPS,"bridge":BRIDGE_MAPS}[a.family]
            rows=list(pool.map(lambda row:measure(out,*row,deadline=deadline),enumerate(maps)))
        report={"not_a_match_result":True,"family":a.family,"seed":1231,"seconds":2,"engine":arena.engine_fingerprint(),
                "maps":rows}
        arena.write(out/"census.json",report)
    print(json.dumps(report,ensure_ascii=False,indent=2))
