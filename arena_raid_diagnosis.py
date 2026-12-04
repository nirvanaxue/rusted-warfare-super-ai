"""Postgame-only explanation of a pure-air league matchup."""
import argparse
import collections
import json
import math
import re
import arena


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--candidate",required=True)
    opt=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",opt.run):
        p.error("invalid run")
    root=arena.RUNS/opt.run
    decisions=arena.read(root/"league-result.json")["decisions"]
    out=[]
    with arena.coordinator_lock(arena.ROOT/".local"):
        for pair in decisions:
            if pair["opponent"]!="air-raid" or pair["challenger"]!=opt.candidate:
                continue
            for r in pair["rows"]:
                side=r["side"]
                d=root/f"pair-{pair['index']:04d}-side-{side}"
                case={"pair":pair["index"],"side":side,"case":pair["case"],"label":r["label"]}
                out.append(case)
                if not r["verified_replay"] or not arena.verify_replay(d,r["result"],trace=True):
                    case["error"]="no verified replay for production diagnosis"
                    continue
                frames=arena.read(d/"replay-trace.json")
                at=next((i for i,f in enumerate(frames) if f["teams"][side]["visible_surface_attack_aircraft"]),None)
                case["first_visible_air_threat_tick"]=frames[at]["tick"] if at is not None else None
                if at is None:
                    continue
                rows=[]
                for frame in frames[max(0,at-3):at+8]:
                    own,enemy=(frame["teams"][s] for s in (side,1-side))
                    loc=(own.get("base_x"),own.get("base_y"))
                    near=0 if None in loc else sum(not w.get("order") and
                        math.hypot(w["x"]-loc[0],w["y"]-loc[1])<460 for w in own["worker_trace"])
                    air=lambda f: [x["progress"] for x in f["factory_trace"] if x["type"]=="airFactory"]
                    rows.append({"tick":frame["tick"],"own_credits":own["credits"],
                                 "own_idle_workers_near_base":near,"own_finished_factories":own["finished_factories"],
                                 "own_air_factory_build_progress":air(own),
                                 "seen_surface_attack_aircraft":own["visible_surface_attack_aircraft"],
                                 "own_air_defense_ready":own["ready_anti_air_types"],
                                 "enemy_air_factory_build_progress":air(enemy),
                                 "enemy_flying_combat":collections.Counter(x["type"] for x in enemy["army_trace"]
                                                                           if x["movement_type"]=="AIR")})
                case["context_window"]=rows
                case["policy_orders_accepted"]=(d/"engine.log").read_text(errors="replace").count(f"RWAI_AIRGUARD team={side} ")
    print(json.dumps({"source":"native postgame; enemy fields are never shown to the live policy","rows":out},
                     ensure_ascii=False,indent=2))
    return int(not out or any("error" in r for r in out))


if __name__=="__main__":
    raise SystemExit(main())
