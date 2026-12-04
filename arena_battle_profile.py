"""Contrast formation, sight and production on completed native replays."""
from collections import Counter
from pathlib import Path
import argparse
import json
import re

import arena

def profile(frame, side):
    s=frame["teams"][side]
    return {"fighting_types":Counter(x["type"] for x in s["army_trace"]),
            "movement_modes":Counter(x.get("movement_type","not-sampled") for x in s["army_trace"]),
            "fighting_value":s["strength_credits"],"visible_opponents":s["visible_enemy_units"],
            "armed_orders":s["army_orders"],"idle_fighters":s["idle_combat"],
            "mines":sum(x["build_progress"]>=1 for x in s["resource_sites"]),
            "credits":s["credits"],"finished_factories":s.get("finished_factories"),
            "visible_surface_attack_aircraft":s.get("visible_surface_attack_aircraft"),
            "ready_anti_air_types":s.get("ready_anti_air_types")}

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--match",type=int,action="append",required=True)
    opt=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",opt.run) or any(i<0 for i in opt.match):p.error("invalid run")
    root=(arena.RUNS/opt.run).resolve()
    bench=arena.read(root/"duel-results.json")
    out=[]
    with arena.coordinator_lock(arena.ROOT/".local"):
        for i in opt.match:
            row=bench["matches"][i]
            work=root/f"match-{i:04d}"
            r=row["result"]
            item={"index":i,"challenger":row["challenger"],"outcome":row["label"],
                  "candidate_side":row["side"],"condition":row["spec"]}
            if not arena.verify_replay(work,r,trace=True):
                item["error"]="native reader did not verify"
                out.append(item)
                continue
            frames=arena.read(work/"replay-trace.json")
            first=[next((x["tick"] for x in frames if x["teams"][s]["visible_enemy_units"]),None) for s in (0,1)]
            selected=[x for x in frames if x["tick"]%3600==0 or x["tick"] in first or x is frames[-1]]
            item["first_visible_sample_ticks"]=first
            def first_sample(side, key, condition):
                return next((frame["tick"] for frame in frames
                             if condition(frame["teams"][side].get(key))), None)
            def first_types(side):
                first_seen={}
                for frame in frames:
                    for name, total in (frame["teams"][side].get("ready_anti_air_types") or {}).items():
                        if total > 0:
                            first_seen.setdefault(name, frame["tick"])
                return first_seen
            item["first_surface_threat_sample_ticks"]=[
                first_sample(s, "visible_surface_attack_aircraft", bool) for s in (0,1)]
            item["first_ready_anti_air_type_sample_ticks"]=[first_types(s) for s in (0,1)]
            item["observations"]=[{"tick":f["tick"],"sides":[profile(f,side) for side in (0,1)]} for f in selected]
            out.append(item)
    print(json.dumps({"source":"postgame native replay only","sample_interval_ticks":600,"profiles":out},
                     indent=2,ensure_ascii=False))
    raise SystemExit(int(any("error" in p for p in out)))
