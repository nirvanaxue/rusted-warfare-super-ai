"""Matched native expansion evidence, separate from the native win/loss verdict."""
from __future__ import annotations
import argparse
from collections import Counter
import json
import re

import arena
from arena_stalemate_probe import read_progress


def mine_observations(samples, side):
    if not samples:
        return None
    def team(sample):
        return next(x for x in sample["teams"] if x["side"]==side)
    def earliest(f):
        return next((x["tick"] for x in samples if f(team(x))),None)
    return {
        "samples":len(samples),
        "last_sample_tick":samples[-1]["tick"],
        "max_finished_mines":max(team(x)["finished_mines"] for x in samples),
        "first_second_mine_sample_tick":earliest(lambda s:s["finished_mines"]>=2),
        "first_third_mine_sample_tick":earliest(lambda s:s["finished_mines"]>=3),
        "first_visible_enemy_building_sample_tick":earliest(lambda s:s["visible_enemy_buildings"]>0),
        "first_ready_hover_engineer_sample_tick":earliest(lambda s:s.get("finished_workers_by_type",{}).get("combatEngineer",0)>0),
        "ready_mines_at_ten_minutes":next(
            (team(x)["finished_mines"] for x in samples if x["tick"]==36000),None),
    }


def known_mines_at_shared_time(ours, theirs, ceiling=36000):
    """Do not reward the arm whose game simply kept running longer."""
    common=sorted((set(ours)&set(theirs)) & set(range(10800,ceiling+1,3600)))
    if not common:
        return None,None
    tick=common[-1]
    return tick,ours[tick]-theirs[tick]


def budget_samples(samples, side):
    """Completed armed bodies, not purchases or a position-specific defense score."""
    out = {}
    for sample in samples:
        team = next(x for x in sample["teams"] if x["side"] == side)
        arms = team.get("armed_by_mobility")
        if arms is not None and "credits" in team and "visible_enemy_units" in team:
            out[sample["tick"]] = {"ready_armed": sum(arms.values()),
                                   "credits": team["credits"],
                                   "visible_enemies": team["visible_enemy_units"]}
    return out


def paired_budget_samples(ours, theirs):
    minutes = (2, 3, 5, 8, 10)
    return [{"game_minute": m, "baseline": theirs[m * 3600], "candidate": ours[m * 3600]}
            for m in minutes if m * 3600 in ours and m * 3600 in theirs]


def compare(ours, theirs):
    return (ours["max_finished_mines"]-theirs["max_finished_mines"]) if ours is not None and theirs is not None else None


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--baseline",required=True)
    p.add_argument("--candidate",required=True)
    args=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",args.run) or args.baseline==args.candidate:
        p.error("invalid run or policies")
    root=arena.RUNS/args.run
    results=arena.read(root/"duel-results.json")["matches"]
    cases={}
    timelines={}
    budget_timelines={}
    for index,row in enumerate(results):
        if row["challenger"] not in (args.baseline,args.candidate):
            continue
        d=root/f"match-{index:04d}"
        side=row["side"]
        log=d/"engine.log"
        txt=log.read_text(errors="replace") if log.is_file() else ""
        geometry=re.search(fr"RWAI_MOBILITY team={side} land=(\d+) hover=(\d+) sites=(\d+) prefer=(true|false)",txt)
        events=Counter(re.findall(fr"RWAI_ISLAND_JOB team={side} tick=\d+ order=([a-z_]+)",txt))
        bridge_events=Counter(re.findall(fr"RWAI_ISLAND_BRIDGE team={side} tick=\d+ order=([a-z_-]+)",txt))
        ferry_events=Counter(re.findall(fr"RWAI_ISLAND_FERRY team={side} tick=\d+ order=([a-z_-]+)",txt))
        spec=row["spec"]
        key=(spec["map"],spec["seed"],spec.get("income",1),row["opponent"],side)
        if row["challenger"] in cases.setdefault(key,{}):
            raise ValueError(f"duplicate paired condition {key}")
        progress=read_progress(d/"native-progress.jsonl")
        timelines[key,row["challenger"]]={
            sample["tick"]: next(x["finished_mines"] for x in sample["teams"] if x["side"]==side)
            for sample in progress
        }
        budget_timelines[key,row["challenger"]]=budget_samples(progress,side)
        cases[key][row["challenger"]]={
            "index":index,"native_label":row["label"],
            "public_topology":list(geometry.groups()) if geometry else None,
            "island_orders":events,"bridge_orders":bridge_events,"ferry_orders":ferry_events,
            "mines":mine_observations(progress,side),
        }
    out=[]
    for k,v in cases.items():
        a,b=v.get(args.baseline),v.get(args.candidate)
        tick,delta=known_mines_at_shared_time(timelines.get((k,args.candidate),{}),
                                              timelines.get((k,args.baseline),{}))
        out.append({"case":k,"baseline":a,"candidate":b,"shared_comparison_tick":tick,
                    "observed_mine_delta":delta,
                    "budget_comparison":paired_budget_samples(budget_timelines.get((k,args.candidate),{}),
                                                              budget_timelines.get((k,args.baseline),{})),
                    "descriptive_peak_delta":compare(b["mines"],a["mines"]) if a and b else None})
    summary=Counter(str(x["observed_mine_delta"]) for x in out)
    print(json.dumps({"baseline":args.baseline,"candidate":args.candidate,
                      "policy_projection":"observations only; never score unresolved games",
                      "mine_delta_frequency":summary,
                      "pairs":out},ensure_ascii=False,indent=2))
    return int(not out)


if __name__=="__main__":
    raise SystemExit(main())
