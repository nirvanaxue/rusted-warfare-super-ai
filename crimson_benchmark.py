"""Local paired skirmishes with fair income, normal fog, and optional native replay checks."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
import re
import time

import arena
import play_local

POLICY = play_local.CRIMSON
BASELINE = "land-mech-room:6:5:500:900"
OPPONENTS = {"old": BASELINE, "guard": "land-guarded:6:5:500:900", "mixed": arena.BASE}
MAPS = {
    "bridge": play_local.MAP,
    "lake": "maps/skirmish/[p2]Lake (2p).tmx",
    "hills": "maps/skirmish/[p2]Hills_(2p)_[By Tstis & KPSS].tmx",
    "cold": "maps/skirmish/[p2]Two_cold_sides (2p).tmx",
    "crossing": "maps/skirmish/[p6]Crossing (6p).tmx",
    "beach": "maps/skirmish/[p2]Beach landing (2p) [by hxyy].tmx",
    "valley": "maps/skirmish/[p6]Valley Pass (6p).tmx",
    "ice": "maps/skirmish/[p2]Ice Island (2p).tmx",
    "big": "maps/skirmish/[p2]Big Island (2p).tmx",
    "strait": "maps/skirmish/[p2]Dire_Straight (2p) [by uber].tmx",
}


def run(args):
    root = arena.RUNS / ("crimson-" + args.run)
    root.mkdir(exist_ok=False, parents=True)
    jobs = []
    for label in args.maps.split(","):
        for opponent in args.against.split(","):
            for seed in args.seeds.split(","):
                for side in (0, 1):
                    for ai in ([POLICY, BASELINE] if args.compare and opponent != "old" else [POLICY]):
                        seats = [ai, OPPONENTS.get(opponent, opponent)]
                        if side == 1:
                            seats.reverse()
                        match = arena.spec(MAPS[label], *seats, int(seed), args.seconds, income=args.income)
                        jobs.append(dict(split=label, side=side, candidate=ai, opponent=opponent, match=match))
    fingerprint = arena.engine_fingerprint()
    arena.write(root / "plan.json", {"jobs": jobs, "fingerprint": fingerprint})
    counts = Counter()
    rows = {}

    def play(i):
        item = jobs[i]
        directory = arena.job(root, i)
        result = arena.run_match(item["match"], directory)
        side = item["side"]
        row = dict(index=i, map=item["split"], side=side, opponent=item["opponent"], policy=item["candidate"])
        if result["status"] != "valid":
            return dict(row, outcome="error", details=result)
        outcome = result["outcome"]
        if outcome == "win" and result["winner"] != side:
            outcome = "loss"
        text = (directory / "engine.log").read_text(encoding="utf-8", errors="replace")
        expected = (f"RWAI_CRIMSON team={side}" in text or f"RWAI_SIEGE team={side} island_opening=true" in text
                    or item["candidate"] != POLICY)
        # start_units counts the map's actual starting units, not the lobby preset ID.
        # Beach landing has five units per side under the standard start preset.
        starting = [5, 5] if item["split"] == "beach" else [1, 1]
        if (not expected or result["start_credits"] != [4000, 4000] or result["income"] != args.income
                or result["start_units"] != starting
                or result["fog"] != "line-of-sight" or result["peace_seconds"] != 0
                or "Exception in thread" in text):
            outcome = "error"
        row.update(outcome=outcome, seconds=round(result["ticks"] / 60, 1), seed=result["seed"],
                   end=[result["end_units"][side], result["end_units"][1-side]],
                   island_fallback=f"RWAI_SIEGE team={side} island_opening=true" in text)
        if args.verify or args.trace:
            row["verified"] = arena.verify_replay(directory, result, trace=args.trace)
        return row

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        tasks = [pool.submit(play, i) for i in range(len(jobs))]
        for task in as_completed(tasks):
            row = task.result()
            rows[row["index"]] = row
            counts[row["outcome"]] += 1
            # Windows may temporarily lock a status file when another process reads it.
            for retry in range(10):
                try:
                    arena.write(root / "status.json", dict(scheduled=len(jobs), completed=len(rows), outcomes=counts))
                    break
                except PermissionError:
                    if retry == 9:
                        raise
                    time.sleep(0.05 * (retry + 1))
            print(*(str(x) for x in row.values()), flush=True)
    if fingerprint != arena.engine_fingerprint():
        raise RuntimeError("Engine changed during testing")
    report = dict(fingerprint=fingerprint, outcomes=counts, rows=[rows[i] for i in range(len(jobs))])
    arena.write(root / "report.json", report)
    print(root, counts, flush=True)
    return int(counts["error"] > 0 or any(row.get("verified") is False for row in rows.values()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=str)
    parser.add_argument("--maps", default="bridge")
    parser.add_argument("--against", default="old,impossible,rush,air-raid,boom")
    parser.add_argument("--seeds", default="23211")
    parser.add_argument("--seconds", type=int, default=1080)
    parser.add_argument("--workers", type=int, default=5)
    parser.add_argument("--income", type=float, default=2.5)
    parser.add_argument("--compare", action="store_true")
    parser.add_argument("--verify", action="store_true")
    parser.add_argument("--trace", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+", args.run):
        parser.error("Invalid run name")
    raise SystemExit(run(args))
