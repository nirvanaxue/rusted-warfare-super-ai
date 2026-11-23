"""Inspect the Round 02 champion's timeouts against the fixed boom policy."""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from hashlib import file_digest
from pathlib import Path
import re
import shutil

import arena


TEAM_SAMPLE = re.compile(
    r"RWAI_TEAM tick=(\d+) team=(\d+) units=(\d+) fighters=(\d+) mines=(\d+)"
    r" visible=(\d+) observed=(\d+) orders=(\d+)"
)


def inspect_case(source, output, index, item, result):
    original = arena.job(source, index)
    destination = arena.job(output, index)
    replay = original / result["replay"]
    copied = destination / result["replay"]
    copied.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(replay, copied)
    with replay.open("rb") as stream:
        digest = file_digest(stream, "sha256").hexdigest()
    states = None
    if arena.verify_replay(destination, result, inspect=True):
        states = arena.read(destination / "replay-state.json")
    samples = []
    for row in TEAM_SAMPLE.finditer((original / "engine.log").read_text(encoding="utf-8", errors="replace")):
        samples.append(tuple(map(int, row.groups())))
    side = item["side"]
    own = [sample for sample in samples if sample[1] == side]
    rival = [sample for sample in samples if sample[1] != side]
    return {
        "match": index, "map": item["match"]["map"], "seed": result["seed"], "side": side,
        "replay_sha256": digest, "native_replay_verified": states is not None,
        "minute_eight_units": result.get("minute_eight_units"),
        "peak_units": result["peak_units"], "end_units": result["end_units"],
        "end_credits": result["end_credits"], "ticks": result["ticks"],
        "first_contact_sample_tick": next((row[0] for row in own if row[6]), None),
        "opponent_contact_sample_tick": next((row[0] for row in rival if row[6]), None),
        "most_extractors": max(row[4] for row in own),
        "last_sample": {"tick": own[-1][0], "army": own[-1][3], "mines": own[-1][4],
                        "visible": own[-1][5], "contact_samples": own[-1][6], "orders": own[-1][7]},
        "replay_start": states[0]["teams"][side] if states else None,
        "replay_end": [states[-1]["teams"][k] for k in (side, 1 - side)] if states else None,
        "max_fighters_near_opponent_base": max(
            (frame["teams"][side].get("fighters_within_450_of_enemy_base", 0) for frame in states), default=0
        ) if states else None,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4, choices=range(1, 9))
    args = parser.parse_args()
    source = arena.RUNS / "round-02"
    output = arena.RUNS / "round-03-review"
    plan = arena.read(source / "plan.json")
    policy = plan["selected"]
    cases = []
    for index, item in enumerate(plan["jobs"]):
        if (item["split"], item["candidate"], item["opponent"]) != ("holdout", policy, "boom"):
            continue
        result = arena.read(arena.job(source, index) / "result.json")
        if result["status"] == "valid" and result["outcome"] == "timeout":
            cases.append((index, item, result))
    if len(cases) != 25:
        raise RuntimeError(f"Expected 25 recorded Round 02 timeouts, found {len(cases)}")
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        reviewed = list(pool.map(lambda case: inspect_case(source, output, *case), cases))
    by_map = {}
    for row in reviewed:
        group = by_map.setdefault(row["map"], Counter())
        group["reviewed"] += 1
        group["verified_replays"] += int(row["native_replay_verified"])
        group["no_contact_samples"] += int(row["first_contact_sample_tick"] is None)
    report = {"run": "round-02", "source_engine": plan["fingerprint"], "policy": policy,
              "opponent": "boom", "matches": len(reviewed), "by_map": by_map, "cases": reviewed}
    path = output / "replay-audit.json"
    arena.write(path, report)
    for name, tally in by_map.items():
        print(name, dict(tally))
    print(path)


if __name__ == "__main__":
    main()
