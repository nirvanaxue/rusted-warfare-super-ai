"""Check the first real factory/air readiness against the forecast in native replays."""
import argparse
from collections import Counter
import json
import re
import arena


def first(frames, side, test):
    return next((x["tick"] for x in frames if test(x["teams"][side])),None)


def summarize(frames, side):
    def air(team):
        return [f for f in team["factory_trace"] if f["type"]=="airFactory"]
    seen=first(frames,side,lambda t:t["visible_surface_attack_aircraft"]>0)
    sight=next((x["teams"][side] for x in frames if x["tick"]==seen),None)
    result={
        "enemy_surface_air_threat_first_seen":seen,
        "first_own_air_production_sample":first(frames,side,lambda t:bool(air(t))),
        "first_ready_own_air_factory_sample":first(frames,side,lambda t:any(f["progress"]>=1 for f in air(t))),
        "first_ready_own_interceptor_sample":first(frames,side,lambda t:t["ready_anti_air_types"].get("c_interceptor",0)>0),
        "first_ready_own_land_factory_sample":first(frames,side,lambda t:any(
            f["type"]=="landFactory" and f["progress"]>=1 for f in t["factory_trace"])),
    }
    if sight:
        result["seen_initial"]={"credits":sight["credits"],"seen":sight["visible_surface_attack_aircraft"],
                                "army_cost":sight["strength_credits"],"ready_anti_air_types":sight["ready_anti_air_types"]}
    return result


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--opponent",required=True)
    p.add_argument("--seed",type=int,action="append",required=True)
    args=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",args.run):
        p.error("invalid run")
    root=arena.RUNS/args.run
    rows=arena.read(root/"duel-results.json")["matches"]
    maps=list(dict.fromkeys(r["spec"]["map"] for r in rows))
    if len(maps)!=len(args.seed):
        p.error("declare one seed per planned map, in manifest order")
    selected=dict(zip(maps,args.seed))
    out=[]
    with arena.coordinator_lock(arena.ROOT/".local"):
        for i,r in enumerate(rows):
            s=r["spec"]
            if r["opponent"]!=args.opponent or s["seed"]!=selected[s["map"]]:
                continue
            directory=root/f"match-{i:04d}"
            side=r["side"]
            entry={"index":i,"side":side,"challenger":r["challenger"],"case":s,"label":r["label"]}
            log=directory/"engine.log"
            if log.is_file():
                markers=re.findall(fr"RWAI_PORTFOLIO team={side} tick=(\d+) first=([A-Z_]+)",
                                   log.read_text(errors="replace"))
                entry["portfolio_accepted"]=Counter(x[1] for x in markers)
                entry["portfolio_first_air_command_ticks"]={
                    role:next((int(t) for t,a in markers if a==role),None) for role in ("AIR","INTERCEPTOR")}
            if r["verified_replay"] and arena.verify_replay(directory,r["result"],trace=True):
                entry["readiness_sample_ticks"]=summarize(arena.read(directory/"replay-trace.json"),side)
            else:
                entry["error"]="native replay not verified"
            out.append(entry)
    print(json.dumps({"source":"native replay (600-tick stride) and accepted own command log","rows":out},
                     ensure_ascii=False,indent=2))
    return int(not out)


if __name__=="__main__":
    raise SystemExit(main())
