"""Run or summarize the paired land-siege benchmark using the RWX arena."""

import argparse
from collections import Counter, defaultdict
from pathlib import Path
import sys
import time

import arena


def make_plan(config, stage, candidate):
    reference = config["champion"]
    development = config["development"]
    holdout = config["holdout"]
    native_seeds = holdout.get("native_seeds", holdout["seeds"])
    development_controls = development.get("control_maps", development["maps"])
    if set(development["maps"] + development_controls) & set(holdout["land_maps"] + holdout["water_maps"]):
        raise ValueError("Development and holdout maps overlap")
    if set(development["seeds"] + development["control_seeds"]) & set(holdout["seeds"] + native_seeds):
        raise ValueError("Development and holdout seeds overlap")
    jobs = []

    def schedule(maps, group, seed_list, opponent, peace_seconds=0, *, single_policy=None):
        for name in maps:
            for seed in seed_list:
                for side in (0, 1):
                    for policy in (single_policy,) if single_policy else policies:
                        sides = (policy, opponent) if side == 0 else (opponent, policy)
                        jobs.append({
                            "candidate": policy, "opponent": opponent, "side": side, "split": group,
                            "match": arena.spec(name, *sides, seed, config["seconds"], peace_seconds=peace_seconds),
                        })

    def suite(maps, terrain, seeds, rush_seeds, impossible_seeds, control_maps=None):
        schedule(maps, f"{terrain}-standard", seeds, "boom")
        schedule(maps, f"{terrain}-late", seeds, "boom", config["warmup_seconds"])
        schedule(control_maps or maps, f"{terrain}-control", rush_seeds, "rush")
        schedule(control_maps or maps, f"{terrain}-control", impossible_seeds, "impossible")

    if stage == "development":
        policies = [reference, *config["candidates"]]
        suite(development["maps"], "land", development["seeds"],
              development["control_seeds"], development["control_seeds"], development_controls)
    else:
        if not candidate or candidate == reference:
            raise ValueError("Holdout needs a single selected candidate")
        policies = [reference, candidate]
        for terrain in ("land", "water"):
            suite(holdout[f"{terrain}_maps"], terrain, holdout["seeds"], holdout["seeds"], native_seeds)
        schedule(holdout["land_maps"], "land-duel-standard", holdout["seeds"], reference,
                 single_policy=candidate)
        schedule(holdout["land_maps"], "land-duel-late", holdout["seeds"], reference, config["warmup_seconds"],
                 single_policy=candidate)
    return {
        "stage": stage, "champion": reference, "policies": policies,
        "fingerprint": arena.engine_fingerprint(), "gate": config["gate"], "jobs": jobs,
    }


def run(directory, config, stage, candidate, workers, hours, plan_builder=make_plan):
    with arena.coordinator_lock(directory):
        plan_file = directory / "plan.json"
        plan = plan_builder(config, stage, candidate)
        if plan_file.exists() and arena.read(plan_file) != plan:
            raise ValueError("This run is bound to a different schedule or engine build")
        arena.write(plan_file, plan)
        (directory / "stop.request").unlink(missing_ok=True)
        started = time.monotonic()
        arena.write(directory / "status.json", {"state": "running"})
        try:
            arena.dispatch(directory, plan, workers, started + hours * 3600)
        finally:
            report = arena.summarize(directory, plan)
            state = "complete" if report["completed"] == report["scheduled"] else "paused"
            arena.write(directory / "status.json", {
                "state": state, "last_session_seconds": round(time.monotonic() - started, 2),
            })
            arena.write(directory / "summary.json", report)
    return report


def read_outcomes(directory, plan):
    outcomes = defaultdict(dict)
    for index, item in enumerate(plan["jobs"]):
        match = item["match"]
        path = arena.job(directory, index)
        result = arena.read(path / "result.json")
        side = item["side"]
        if (result["status"] != "valid" or arena.read(path / "match.json") != match
                or any(result[key] != match[key] for key in ("map", "seed", "peace_seconds"))
                or (result["fog"], result["income"], result["start_credits"]) != ("line-of-sight", match.get("income", 1), [4000, 4000])
                or result["outcome"] == "timeout" and result["ticks"] != match["seconds"] * 60
                or result["outcome"] == "win" and result.get("winner") not in (0, 1)
                or not (path / result["replay"]).is_file()):
            raise ValueError(f"Invalid fixture result at {path}")
        water = str(item["split"].startswith("water-")).lower()
        opening = f"RWAI_SIEGE team={side} island_opening={water} "
        if opening not in (path / "engine.log").read_text(encoding="utf-8", errors="replace"):
            raise ValueError(f"Unexpected terrain branch at {path}")
        outcome = result["outcome"]
        if outcome == "win":
            outcome = "win" if result["winner"] == side else "loss"
        group = outcomes[(item["split"], item["opponent"], item["candidate"])]
        fixture = (match["map"], match["seed"], side)
        if fixture in group:
            raise ValueError(f"Duplicate fixture at {path}")
        group[fixture] = outcome
    return outcomes


def paired_summary(reference, candidate):
    if not reference or reference.keys() != candidate.keys():
        raise ValueError("Missing matched results")
    transitions = Counter()
    by_map = defaultdict(Counter)
    by_map_side = defaultdict(lambda: [Counter(), Counter()])
    by_side = [Counter(), Counter()]
    by_seed = defaultdict(Counter)
    for fixture, old in reference.items():
        name, seed, side = fixture
        new = candidate[fixture]
        transitions[(old, new)] += 1
        for group in (by_map[name], by_side[side], by_map_side[name][side], by_seed[seed]):
            group[f"reference_{old}"] += 1
            group[f"candidate_{new}"] += 1
            group["win_gain"] += (new == "win") - (old == "win")
            group["loss_change"] += (new == "loss") - (old == "loss")
    def counts(outcomes):
        tally = Counter(outcomes.values())
        return {key: tally[key] for key in ("win", "loss", "timeout", "draw")}

    return {
        "matches_per_policy": len(reference),
        "reference": counts(reference), "candidate": counts(candidate),
        "transitions": {f"{old}_to_{new}": n for (old, new), n in sorted(transitions.items())},
        "win_gain": sum(row["win_gain"] for row in by_map.values()),
        "loss_change": sum(row["loss_change"] for row in by_map.values()),
        "different_outcomes": sum(n for (old, new), n in transitions.items() if old != new),
        "by_map": dict(by_map), "by_side": by_side, "by_map_side": dict(by_map_side), "by_seed": dict(by_seed),
    }


def land_passes(row, gate):
    gains = [scores["win_gain"] for scores in row["by_map"].values()]
    return (
        row["win_gain"] / row["matches_per_policy"] >= gate["minimum_win_gain_fraction"]
        and row["loss_change"] <= 0 and min(gains) >= 0
        and sum(gain > 0 for gain in gains) >= gate["minimum_improved_land_maps"]
        and all(scores["win_gain"] > 0 for scores in row["by_side"])
    )


def control_passes(row, tolerance):
    return row["win_gain"] >= -tolerance and row["loss_change"] <= tolerance


def report(directory):
    plan = arena.read(directory / "plan.json")
    outcomes = read_outcomes(directory, plan)
    groups = sorted({(split, opponent) for split, opponent, _ in outcomes if not split.startswith("land-duel-")})
    reference = plan["champion"]
    comparisons = {}
    gate = plan["gate"]
    native_tolerance = gate.get("native_outcome_tolerance")
    for policy in plan["policies"][1:]:
        rows = {
            f"{split}/{opponent}": paired_summary(outcomes[(split, opponent, reference)],
                                                  outcomes[(split, opponent, policy)])
            for split, opponent in groups
        }
        standard = rows["land-standard/boom"]
        late = rows["land-late/boom"]
        no_control_regression = all(
            control_passes(row, (native_tolerance or 0) if group.endswith("/impossible") else 0)
            for group, row in rows.items() if group.startswith("land-control/")
        )
        record = {
            "groups": rows,
            "standard_passed": (control_passes(standard, 0) if gate.get("standard_is_control")
                                else land_passes(standard, gate)),
            "late_passed": land_passes(late, gate),
            "controls_passed": no_control_regression,
        }
        if plan["stage"] == "development":
            historical = arena.read(arena.ROOT / "reports" / "round-03-review.json")["cases"]
            old = outcomes[("land-standard", "boom", reference)]
            new = outcomes[("land-standard", "boom", policy)]
            cases = []
            for case in historical:
                fixture = (case["map"], case["seed"], case["side"])
                if fixture in old:
                    cases.append({
                        "round_02_match": case["match"], "map": fixture[0], "seed": fixture[1], "side": fixture[2],
                        "reference": old[fixture], "candidate": new[fixture],
                    })
            if len(cases) != 15 or any(case["reference"] != "timeout" for case in cases):
                raise ValueError("Historical timeouts did not all reproduce")
            recovered = sum(case["candidate"] == "win" for case in cases)
            record.update(historical_cases=cases, historical_wins=recovered,
                          historical_passed=recovered >= gate["minimum_recovered_historical_timeouts"])
        elif any(group.startswith("water-") for group in rows):
            # Native Impossible draws randomness outside the room seed. The water
            # policy itself is identical, so only fixed bots are used for equality.
            record["water_passed"] = all(
                row["different_outcomes"] == 0
                for group, row in rows.items() if group.startswith("water-")
                and (native_tolerance is None or not group.endswith("/impossible"))
            )
        record["passed"] = all(value for key, value in record.items() if key.endswith("_passed"))
        comparisons[policy] = record
    result = {
        "run": directory.name, "stage": plan["stage"], "matches": len(plan["jobs"]), "reference": reference,
        "engine_fingerprint": plan["fingerprint"], "thresholds": gate, "comparisons": comparisons,
    }
    if plan["stage"] == "holdout":
        result["direct_duels"] = {}
        for (split, _, _), games in outcomes.items():
            if not split.startswith("land-duel-"):
                continue
            by_map = defaultdict(Counter)
            by_side = [Counter(), Counter()]
            for (name, _, side), outcome in games.items():
                by_map[name][outcome] += 1
                by_side[side][outcome] += 1
            result["direct_duels"][split] = {
                "matches": len(games), "outcomes": Counter(games.values()),
                "by_map": dict(by_map), "by_side": by_side,
            }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("development", "holdout", "report"))
    parser.add_argument("--run", required=True)
    parser.add_argument("--candidate")
    parser.add_argument("--config", type=Path, default=arena.ROOT / "training-land-siege.json")
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=4)
    parser.add_argument("--hours", type=float, default=8)
    args = parser.parse_args()
    if not args.run or any(not (c.isascii() and (c.isalnum() or c in "-_")) for c in args.run):
        parser.error("--run must contain only ASCII letters, numbers, dashes or underscores")
    if args.hours <= 0:
        parser.error("--hours must be positive")
    directory = arena.RUNS / args.run
    if args.command != "report":
        summary = run(directory, arena.read(args.config), args.command, args.candidate, args.workers, args.hours)
        if summary["completed"] != summary["scheduled"]:
            print(f"{summary['completed']}/{summary['scheduled']} matches, {summary['errors']} errors")
            return 1
    data = report(directory)
    arena.write(directory / "paired-report.json", data)
    for policy, result in data["comparisons"].items():
        print(policy, {k: v for k, v in result.items() if k.endswith("passed") or k == "historical_wins"})
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError) as error:
        sys.exit(str(error))
