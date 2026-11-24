"""Inspect paired early-pressure replays at ten-second intervals."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from math import hypot
from pathlib import Path
import shutil

import arena


def opening_summary(frames, side):
    result = []
    previous = set()
    for frame in frames:
        if frame["tick"] > 21600:
            break
        team = frame["teams"][side]
        fighters = team["army_trace"]
        alive = {unit["id"] for unit in fighters}
        home = team.get("base_x"), team.get("base_y")
        result.append({
            "tick": frame["tick"],
            "visible_enemy_units": team["visible_enemy_units"],
            "fighters": len(fighters),
            "idle_fighters": sum("order" not in unit for unit in fighters),
            "fighters_removed_since_sample": len(previous - alive),
            "fighters_over_380_from_home": (
                sum(hypot(unit["x"] - home[0], unit["y"] - home[1]) > 380 for unit in fighters)
                if None not in home else None
            ),
        })
        previous = alive
    return {
        "first_visible_tick": next((row["tick"] for row in result if row["visible_enemy_units"]), None),
        "largest_sampled_fighter_drop": max((row["fighters_removed_since_sample"] for row in result), default=0),
        "sample_ticks": 600,
        "opening": result,
    }


def verify_and_trace(root, plan, index, output):
    job = plan["jobs"][index]
    source = arena.job(root, index)
    result = arena.read(source / "result.json")
    if result["status"] != "valid":
        raise ValueError(f"Invalid source result for {source}")
    dest = arena.job(output, index)
    replay = Path(result["replay"])
    if replay != Path("replays/match.replay"):
        raise ValueError(f"Unexpected replay path for {source}")
    target = dest / replay
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source / replay, target)
    ok = arena.verify_replay(dest, result, trace=True)
    row = {"match": index, "policy": job["candidate"], "side": job["side"], "verified": ok}
    if ok:
        row.update(opening_summary(arena.read(dest / "replay-trace.json"), job["side"]))
    return row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", required=True)
    parser.add_argument("--match", type=int, required=True, action="append")
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=2)
    args = parser.parse_args()
    if not args.run or any(not (c.isascii() and (c.isalnum() or c in "-_")) for c in args.run):
        parser.error("Use an ASCII run name")
    source = arena.RUNS / args.run
    plan = arena.read(source / "plan.json")
    indices = list(dict.fromkeys(args.match))
    if any(index < 0 or index >= len(plan["jobs"]) for index in indices):
        parser.error("Match index is outside the pinned plan")
    output = arena.RUNS / ("pressure-trace-" + args.run)
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        rows = list(pool.map(lambda index: verify_and_trace(source, plan, index, output), indices))
    report = {"source_run": args.run, "source_engine": plan["fingerprint"],
              "inspection_engine": arena.engine_fingerprint(), "matches": rows}
    arena.write(output / "opening-summary.json", report)
    for row in rows:
        print(row["match"], row["policy"], row["verified"], row.get("first_visible_tick"))
    return 0 if all(row["verified"] for row in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main())
