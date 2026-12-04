"""Extract timeline evidence from verified native replay, not from the live bot."""
import argparse
import json
from pathlib import Path
import re
import subprocess

import arena


def side_metrics(trace, side):
    events = [(r["tick"], r["teams"][side]) for r in trace]
    if not events:
        raise ValueError("empty verified replay trace")
    ticks, finished, stock, first, peak = [], [], [], None, 0
    capacity = []
    for tick, team in events:
        mines = sum(x["build_progress"] >= 1 for x in team.get("resource_sites", []))
        if mines and first is None:
            first = tick
        peak = max(peak, mines)
        ticks.append(tick)
        finished.append(mines)
        stock.append(team["strength_credits"])
        if "finished_factories" in team:
            capacity.append({"tick": tick, **{k: team[k] for k in
                ("credits", "finished_factories", "unfinished_factories", "idle_factories", "free_workers")}})
    bins = None
    if capacity:
        rich = [row for row in capacity if row["credits"] >= 2400]
        bins = {"ready_but_idle": 0, "at_least_one_busy": 0, "only_construction": 0, "none": 0}
        for row in rich:
            ready, idle = row["finished_factories"], row["idle_factories"]
            category = ("ready_but_idle" if ready == idle else "at_least_one_busy") if ready else (
                "only_construction" if row["unfinished_factories"] else "none")
            bins[category] += 1
    return {"first_completed_mine_sample_tick": first, "peak_completed_mines_sampled": peak,
            "peak_fighting_unit_value_sampled": max(stock),
            "rich_samples_by_production_state": bins,
            "factory_samples": [x for i, x in enumerate(capacity)
                                if x["tick"] % 3600 == 0 or i == len(capacity)-1],
            "keyframes": [{"tick": tick, "completed_mines": mines, "fighting_unit_value": value}
                          for i, (tick, mines, value) in enumerate(zip(ticks, finished, stock))
                          if tick % 3600 == 0 or i == len(ticks) - 1]}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", required=True)
    p.add_argument("--match", type=int, action="append", required=True)
    opt = p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+", opt.run) or any(i < 0 for i in opt.match):
        p.error("invalid run or match")
    # Same .local lock as the build; no rebuild can replace JARs during a batch.
    with arena.coordinator_lock(arena.ROOT / ".local"):
        root = (arena.RUNS / opt.run).resolve()
        run = arena.read(root / "duel-results.json")
        same_engine = run["engine"] == arena.engine_fingerprint()
        out = []
        for index in opt.match:
            d = root / f"match-{index:04d}"
            row = run["matches"][index]
            result = row["result"]
            item = {"index": index, "challenger_side": row["side"], "outcome": row["label"], "spec": row["spec"]}
            try:
                if result["status"] != "valid" or not arena.verify_replay(d, result, trace=True):
                    raise RuntimeError("current native replay reader failed")
                trace = arena.read(d / "replay-trace.json")
                item["sides"] = [side_metrics(trace, s) for s in (0, 1)]
            except (OSError, ValueError, RuntimeError, subprocess.TimeoutExpired) as exc:
                item["error"] = str(exc)
            out.append(item)
        print(json.dumps({"run": opt.run, "matches": out, "original_engine": same_engine,
                          "sample_interval_ticks": 600}, ensure_ascii=False, indent=2))
        return int(any("error" in row for row in out))


if __name__ == "__main__":
    raise SystemExit(main())
