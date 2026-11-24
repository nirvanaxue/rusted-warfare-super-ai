"""Evaluate ordinary land openings and retain the established regression controls."""

import argparse
from collections import Counter, defaultdict
from pathlib import Path
import sys

import arena
import land_benchmark


def make_plan(config, stage, candidate):
    reference = config["champion"]
    development, holdout = config["development"], config["holdout"]
    warmup = config.get("warmup_seconds", 480 if holdout.get("late_seeds") else 0)
    if not 0 <= warmup < 1500:
        raise ValueError("Expected a warm-up shorter than the match")
    training_maps = set(development["maps"]) | set(development.get("varied_maps", {}))
    if training_maps & set(holdout["maps"] + holdout["water_maps"]):
        raise ValueError("Opening development and holdout maps overlap")
    training_seeds = {seed for seeds in development["maps"].values() for seed in seeds}
    training_seeds.update(seed for seeds in development.get("varied_maps", {}).values() for seed in seeds)
    formal_seeds = set(holdout["seeds"] + holdout["control_seeds"] + holdout["native_seeds"])
    if warmup:
        formal_seeds.update(holdout["late_seeds"])
    if training_seeds & formal_seeds:
        raise ValueError("Opening development and holdout seeds overlap")
    jobs = []
    policies = [reference, *config["candidates"]] if stage == "development" else [reference, candidate]
    if None in policies or len(set(policies)) != len(policies):
        raise ValueError("Expected distinct policies")

    def schedule(group, name, seeds, opponent, peace=0, roster=None):
        for seed in seeds:
            for side in (0, 1):
                for policy in policies if roster is None else roster:
                    seats = (policy, opponent) if side == 0 else (opponent, policy)
                    jobs.append({"candidate": policy, "side": side, "opponent": opponent, "split": group,
                                 "match": arena.spec(name, *seats, seed, 1500, peace_seconds=peace)})

    if stage == "development":
        for name, seeds in development["maps"].items():
            schedule("land-standard", name, seeds, "boom")
        if warmup:
            for name, seeds in development["maps"].items():
                schedule("land-late", name, seeds[:1], "boom", warmup)
        for name, seeds in development["maps"].items():
            schedule("land-control", name, seeds[:1], "rush")
        for name, seeds in development.get("varied_maps", {}).items():
            for opponent in config["varied_opponents"]:
                schedule("land-variety", name, seeds, opponent)
    else:
        for name in holdout["maps"]:
            schedule("land-standard", name, holdout["seeds"], "boom")
        for name in holdout["maps"]:
            if warmup:
                schedule("land-late", name, holdout["late_seeds"], "boom", warmup)
            schedule("land-control", name, holdout["control_seeds"], "rush")
            schedule("land-control", name, holdout["native_seeds"], "impossible")
            for opponent in config["varied_opponents"]:
                schedule("land-variety", name, holdout["control_seeds"], opponent)
            schedule("land-duel-standard", name, holdout["control_seeds"], reference, roster=[candidate])
        for name in holdout["water_maps"]:
            schedule("water-standard", name, holdout["control_seeds"], "boom")
            if warmup:
                schedule("water-late", name, holdout["control_seeds"], "boom", warmup)
            schedule("water-control", name, holdout["control_seeds"], "rush")
    return {"stage": stage, "champion": reference, "policies": policies, "jobs": jobs,
            "fingerprint": arena.engine_fingerprint(), "gate": config["gate"]}


def report(directory):
    plan = arena.read(directory / "plan.json")
    outcomes = land_benchmark.read_outcomes(directory, plan)
    reference = plan["champion"]
    gate = plan["gate"]
    groups = sorted({(split, opponent) for split, opponent, _ in outcomes if not split.startswith("land-duel-")})
    comparisons = {}
    for policy in plan["policies"][1:]:
        rows = {f"{split}/{opponent}": land_benchmark.paired_summary(
            outcomes[split, opponent, reference], outcomes[split, opponent, policy])
            for split, opponent in groups}
        primary = rows["land-standard/boom"]
        standard_ok = (land_benchmark.land_passes(primary, gate)
                       and primary["candidate"]["timeout"] < primary["reference"]["timeout"]
                       and primary["transitions"].get("timeout_to_win", 0) >= gate["minimum_timeout_conversions"])
        late = rows.get("land-late/boom")
        late_ok = land_benchmark.control_passes(late, 0) if late is not None else None
        controls = {group: land_benchmark.control_passes(
            row, gate["native_outcome_tolerance"] if group.endswith("/impossible") else 0)
            for group, row in rows.items() if group.startswith("land-control/")}
        water = [row for group, row in rows.items() if group.startswith("water-")]
        variety = [row for group, row in rows.items() if group.startswith("land-variety/")]
        water_ok = all(row["different_outcomes"] == 0 for row in water) if water else None
        variety_ok = all(row["win_gain"] >= 0 and row["loss_change"] <= gate["variety_loss_tolerance"]
                         for row in variety) if variety else None
        comparisons[policy] = {
            "groups": rows, "standard_passed": standard_ok,
            "controls": controls, "water_passed": water_ok, "variety_passed": variety_ok,
            "passed": standard_ok and late_ok is not False and all(controls.values())
            and water_ok is not False and variety_ok is not False,
        }
        if late is not None:
            comparisons[policy]["late_passed"] = late_ok
    duels = outcomes.get(("land-duel-standard", reference, plan["policies"][-1]), {})
    by_map = defaultdict(Counter)
    by_side = [Counter(), Counter()]
    for (name, _, side), outcome in duels.items():
        by_map[name][outcome] += 1
        by_side[side][outcome] += 1
    return {
        "run": directory.name, "stage": plan["stage"], "matches": len(plan["jobs"]), "reference": reference,
        "engine_fingerprint": plan["fingerprint"], "thresholds": gate, "comparisons": comparisons,
        "direct_duels": {"matches": len(duels), "outcomes": Counter(duels.values()),
                         "by_map": dict(by_map), "by_side": by_side},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("development", "holdout", "report"))
    parser.add_argument("--run", required=True)
    parser.add_argument("--candidate")
    parser.add_argument("--config", type=Path, default=arena.ROOT / "training-land-opening.json")
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=4)
    parser.add_argument("--hours", type=float, default=8)
    args = parser.parse_args()
    if not args.run or any(not (c.isascii() and (c.isalnum() or c in "-_")) for c in args.run) or args.hours <= 0:
        parser.error("Use an ASCII run name and positive duration")
    directory = arena.RUNS / args.run
    if args.command != "report":
        summary = land_benchmark.run(directory, arena.read(args.config), args.command, args.candidate,
                                     args.workers, args.hours, make_plan)
        if summary["completed"] != summary["scheduled"]:
            print(f"{summary['completed']}/{summary['scheduled']} matches, {summary['errors']} errors")
            return 1
    data = report(directory)
    arena.write(directory / "paired-report.json", data)
    for policy, record in data["comparisons"].items():
        print(policy, {key: value for key, value in record.items() if key != "groups"})
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError) as error:
        sys.exit(str(error))
