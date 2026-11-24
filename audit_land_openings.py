"""Replay the Round 04 champion's formal land-opening timeouts."""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from hashlib import file_digest
import shutil

import arena
from audit_timeouts import TEAM_SAMPLE


SOURCES = ("round-04-guarded-holdout", "round-04-late-confirmation")
POLICY = "land-guarded:6:5:500:900"
SPLITS = ("land-standard", "land-duel-standard")


def fixtures():
    rows = []
    for name in SOURCES:
        root = arena.RUNS / name
        plan = arena.read(root / "plan.json")
        for index, item in enumerate(plan["jobs"]):
            if item["candidate"] != POLICY or item["split"] not in SPLITS:
                continue
            result = arena.read(arena.job(root, index) / "result.json")
            if result["status"] == "valid" and result["outcome"] == "timeout":
                rows.append((root, index, item, result))
    return rows


def inspect(root, index, item, result):
    original = arena.job(root, index)
    destination = arena.job(arena.RUNS / "round-05-opening-review" / root.name, index)
    replay = original / result["replay"]
    cached = destination / result["replay"]
    cached.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(replay, cached)
    with replay.open("rb") as stream:
        digest = file_digest(stream, "sha256").hexdigest()
    verified = arena.verify_replay(destination, result, inspect=True)
    side = item["side"]
    samples = [tuple(map(int, row.groups())) for row in TEAM_SAMPLE.finditer(
        (original / "engine.log").read_text(encoding="utf-8", errors="replace")) if int(row[2]) == side]
    teams = arena.read(destination / "replay-state.json") if verified else []
    own = [frame["teams"][side] for frame in teams]
    last = teams[-1]["teams"] if teams else []
    row = {
        "run": root.name, "match": index, "split": item["split"], "map": result["map"],
        "seed": result["seed"], "side": side, "sha256": digest, "native_replay_verified": verified,
        "first_contact_sample_tick": next((s[0] for s in samples if s[6]), None),
        "minutes_with_visible_enemy": sum(s[5] > 0 for s in samples),
        "minutes_with_army": sum(s[3] > 0 for s in samples),
        "peak_fighters": max(s[3] for s in samples), "peak_mines": max(s[4] for s in samples),
        "end_fighters": samples[-1][3], "end_observations": samples[-1][6], "end_orders": samples[-1][7],
    }
    if verified:
        row.update(
            base_land_groups=[team["base_land_group"] for team in teams[0]["teams"]],
            peak_fighters_near_enemy_hq=max(s.get("fighters_within_450_of_enemy_base", 0) for s in own),
            minutes_with_artillery_in_range=sum(s["artillery_in_range_of_armed_structure"] > 0 for s in own),
            terminal_idle_fighters=own[-1]["idle_combat"],
            terminal_own_units=last[side]["units"], terminal_enemy_units=last[1 - side]["units"],
        )
    return row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=4)
    args = parser.parse_args()
    rows = fixtures()
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        cases = list(pool.map(lambda row: inspect(*row), rows))
    by_split = {}
    for split in SPLITS:
        group = [case for case in cases if case["split"] == split]
        tally = Counter()
        for case in group:
            tally.update(matches=1, replays_verified=case["native_replay_verified"],
                         no_contact=case["first_contact_sample_tick"] is None,
                         no_sampled_fighter_near_enemy_hq=case.get("peak_fighters_near_enemy_hq") == 0,
                         any_sampled_artillery_in_range=case.get("minutes_with_artillery_in_range", 0) > 0)
        by_split[split] = dict(tally)
    report = {"policy": POLICY, "inspection_engine": arena.engine_fingerprint(), "by_split": by_split, "cases": cases}
    arena.write(arena.RUNS / "round-05-opening-review" / "review.json", report)
    print(by_split)


if __name__ == "__main__":
    main()
