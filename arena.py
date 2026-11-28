"""Run the RWX training arena locally. Python 3.12+, standard library only."""

import argparse
from collections import Counter, defaultdict
from concurrent.futures import FIRST_COMPLETED, ThreadPoolExecutor, wait
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time


ROOT = Path(__file__).resolve().parent
RUNS = ROOT / "runs"
BASE = "adaptive:3:5:650:900"
OPPONENTS = ("impossible", "rush", "boom")


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def default_policy():
    path = ROOT / "champion.json"
    return read(path)["policy"] if path.is_file() else BASE


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    # Match directories and the coordinator each have a single writer.
    temporary = path.with_suffix(path.suffix + ".partial")
    temporary.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    temporary.replace(path)


def paths():
    lock = read(ROOT / "environment.json")
    local = ROOT / ".local"
    if sys.platform == "win32":
        jdk, executable, bootstrap = lock["jdk"], "java.exe", r".\bootstrap.ps1"
    elif sys.platform == "linux":
        jdk = read(ROOT / "environment-linux.json")["jdk"]
        executable, bootstrap = "java", "python3 bootstrap_linux.py"
    else:
        raise RuntimeError(f"No locked toolchain for {sys.platform}.")
    sdk = local / "toolchains" / jdk["folder"] / "bin" / executable
    source = local / "upstream" / lock["rwx"]["folder"]
    libraries = source / "desktop" / "build" / "headless" / "lib"
    if not (sdk.is_file() and any(libraries.glob("*.jar"))):
        raise RuntimeError(f"Build the headless distribution first with {bootstrap}.")
    return sdk, libraries


def launch_arguments(directory, *, income=1):
    sdk, libraries = paths()
    source = libraries.parents[3]
    isolated_home = []
    if sys.platform == "linux":
        native_cache = ROOT / ".local" / "skiko-native-cache"
        native_cache.mkdir(mode=0o700, parents=True, exist_ok=True)
        # Skiko locks its content-addressed native extraction. Share only that
        # cache, not game preferences, saves, temporary files or replay data.
        isolated_home = [f"-Duser.home={directory}", f"-Djava.io.tmpdir={directory}",
                         f"-Dskiko.data.path={native_cache}"]
    return [
        str(sdk), "-Xms128m", "-Xmx768m", "-Dfile.encoding=UTF-8",
        "-Djava.awt.headless=true", f"-Dlaunch.dir={directory}", *isolated_home,
        f"-Drwx.assetsDir={source / 'assets'}",
        f"-Drwai.roomIncome={income}",
        "-cp", str(libraries / "*"), "io.github.rwx.headless.TrainingMain",
    ]


def engine_environment(directory):
    if sys.platform != "linux":
        return None
    return {
        **os.environ,
        "XDG_DATA_HOME": str(directory / "xdg-data"),
        "XDG_CACHE_HOME": str(directory / "xdg-cache"),
        "XDG_CONFIG_HOME": str(directory / "xdg-config"),
        "XDG_STATE_HOME": str(directory / "xdg-state"),
    }


def run_match(spec, directory):
    directory.mkdir(parents=True, exist_ok=True)
    write(directory / "match.json", spec)
    engine_result = directory / "engine.json"
    engine_result.unlink(missing_ok=True)
    command = [
        *launch_arguments(directory, income=spec.get("income", 1)),
        spec["map"], *spec["policies"], str(spec["seed"]), str(spec["seconds"] or 0),
        str(spec.get("peace_seconds", 0)),
    ]
    if "role_fixture" in spec:
        command.append(spec["role_fixture"])
    started = time.monotonic()
    status = "error"
    try:
        with (directory / "engine.log").open("wb") as log:
            completed = subprocess.run(command, cwd=directory, stdout=log, stderr=subprocess.STDOUT,
                                       env=engine_environment(directory),
                                       timeout=spec.get("wall_seconds", 600), check=False)
        if completed.returncode == 0 and engine_result.is_file():
            data = read(engine_result)
            outcomes = ("win", "draw") if spec["seconds"] is None else ("win", "draw", "timeout")
            if data.get("outcome") in outcomes and (spec["seconds"] is not None
                                                    or data.get("termination") == "native"):
                replay = directory / data["replay"]
                if replay.is_file() and replay.stat().st_size > 0:
                    result = {**data, "status": "valid", "wall_seconds": round(time.monotonic() - started, 2)}
                    write(directory / "result.json", result)
                    return result
        reason = f"engine code {completed.returncode}, missing or invalid result/replay"
    except KeyboardInterrupt:
        status, reason = "stopped", "Stopped by the operator; no outcome recorded"
    except subprocess.TimeoutExpired:
        reason = "wall-clock deadline exceeded"
    except (OSError, ValueError, KeyError) as error:
        reason = str(error)
    result = {"status": status, "reason": reason, "wall_seconds": round(time.monotonic() - started, 2)}
    write(directory / "result.json", result)
    return result


def verify_replay(directory, result, *, inspect=False, trace=False, audit_air=False, audit_siege=False, audit_approach=False):
    replay_name = Path(result["replay"]).name
    if audit_approach:
        mode, log_name = "--audit-approach-replay", "replay-approach.log"
    elif audit_siege:
        mode, log_name = "--audit-siege-replay", "replay-siege.log"
    elif audit_air:
        mode, log_name = "--audit-air-replay", "replay-air.log"
    elif trace:
        mode, log_name = "--trace-replay", "replay-trace.log"
    elif inspect:
        mode, log_name = "--inspect-replay", "replay-inspection.log"
    else:
        mode, log_name = "--verify-replay", "replay-check.log"
    command = [
        *launch_arguments(directory),
        mode, replay_name, str(result["ticks"]),
    ]
    log_path = directory / log_name
    with log_path.open("wb") as log:
        completed = subprocess.run(command, cwd=directory, stdout=log, stderr=subprocess.STDOUT,
                                   env=engine_environment(directory),
                                   timeout=None if result.get("termination") == "native" else 120, check=False)
    if completed.returncode != 0:
        return False
    report = log_path.read_text(encoding="utf-8", errors="replace")
    return ("RWAI_REPLAY_OK" in report and "end of replay block found" in report
            and "checksums don't match" not in report
            and "This replay might be out of sync" not in report)


def spec(map_name, left, right, seed, seconds, wall_seconds=600, peace_seconds=0, *, income=1):
    if seconds is None:
        if peace_seconds:
            raise ValueError("Uncapped matches must allow play from the start")
        wall_seconds = None
    match = {"map": map_name, "policies": [left, right], "seed": seed,
             "seconds": seconds, "wall_seconds": wall_seconds, "peace_seconds": peace_seconds}
    if income != 1:
        match["income"] = income
    return match


def job(directory, index):
    return directory / f"match-{index:04d}"


def valid(directory, index):
    path = job(directory, index) / "result.json"
    return path.is_file() and read(path).get("status") == "valid"


def engine_fingerprint():
    sdk, libraries = paths()
    digest = hashlib.sha256()
    digest.update((ROOT / "environment.json").read_bytes())
    if sys.platform == "linux":
        digest.update((ROOT / "environment-linux.json").read_bytes())
        digest.update((sdk.parents[1] / "release").read_bytes())
    for jar in sorted(libraries.glob("*.jar")):
        digest.update(jar.name.encode())
        with jar.open("rb") as stream:
            digest.update(hashlib.file_digest(stream, "sha256").digest())
    return digest.hexdigest()


def make_plan(config, duration, champion=BASE):
    if not config["development"] or not config["seeds"]:
        raise ValueError("Training needs at least one development map and seed")
    if set(config["development"]) & set(config["holdout"]):
        raise ValueError("Development and holdout maps must be disjoint")
    if config["holdout"] and not config["holdout_seeds"]:
        raise ValueError("Holdout maps require at least one seed")
    focus = config.get("boom_focus")
    if focus and (not 0 < focus["warmup_seconds"] < config["seconds"]
                  or not 0 < focus["win_gain_fraction"] <= 1
                  or not 2 <= focus["improved_maps"] <= len(config["holdout"])
                  or len(config["holdout_seeds"]) < 2
                  or focus.get("control_loss_tolerance", 0) < 0
                  or set(config["seeds"]) & set(config["holdout_seeds"])):
        raise ValueError("Boom-focused validation needs a warm-up, independent seeds, and multiple holdout maps")
    fields = champion.split(":")
    attack, expansion, reserve, siege = map(int, fields[1:])
    candidates = [champion]
    if "candidates" in config:
        candidates.extend(config["candidates"])
    else:
        for index, adjustment in enumerate((1, 1, 250, 300)):
            for direction in (-1, 1):
                values = [attack, expansion, reserve, siege]
                values[index] = max(1, values[index] + direction * adjustment)
                candidates.append(fields[0] + ":" + ":".join(map(str, values)))
    candidates = list(dict.fromkeys(candidates))
    jobs = []
    # Candidate and champion see the exact same schedule. Interleave them so an
    # interruption can still leave complete paired observations.
    suites = [("development", opponent, 0) for opponent in OPPONENTS]
    if focus:
        suites = [("development", "boom", 0),
                  ("development-late", "boom", focus["warmup_seconds"])]
    for name in config["development"]:
        for split, opponent, peace in suites:
            for seed in config["seeds"]:
                for side in (0, 1):
                    for candidate in candidates:
                        sides = (candidate, opponent) if side == 0 else (opponent, candidate)
                        jobs.append({"candidate": candidate, "opponent": opponent, "side": side, "split": split,
                                     "match": spec(name, *sides, seed, config["seconds"], peace_seconds=peace)})
    return {"jobs": jobs, "holdout": config["holdout"], "holdout_seeds": config["holdout_seeds"],
            "seconds": config["seconds"], "budget": duration,
            "champion": champion, "fingerprint": engine_fingerprint(), "boom_focus": focus}


def summarize(directory, plan):
    results = defaultdict(lambda: {"matches": 0, "wins": 0, "draws": 0, "timeouts": 0, "losses": 0})
    errors = 0
    for index, item in enumerate(plan["jobs"]):
        path = job(directory, index) / "result.json"
        if not path.exists():
            continue
        result = read(path)
        if result["status"] != "valid":
            errors += 1
            continue
        group = results[(item["split"], item["candidate"], item["opponent"])]
        group["matches"] += 1
        if result["outcome"] == "win":
            group["wins" if result["winner"] == item["side"] else "losses"] += 1
        else:
            group["timeouts" if result["outcome"] == "timeout" else "draws"] += 1
    rows = [{"split": k[0], "policy": k[1], "opponent": k[2], **v} for k, v in sorted(results.items())]
    completed = sum(row["matches"] for row in rows)
    deployable = plan["champion"]
    selected = plan.get("selected")
    gate = None
    if selected and selected != deployable and completed == len(plan["jobs"]):
        # Holdout performance is a release gate only. Its results never feed the search.
        pairs = [(results[("holdout", selected, opponent)], results[("holdout", deployable, opponent)])
                 for opponent in OPPONENTS]
        regression_ok = all(new["matches"] == old["matches"] > 0 and new["wins"] >= old["wins"]
                            for new, old in pairs)
        if plan.get("boom_focus"):
            tolerance = plan["boom_focus"].get("control_loss_tolerance")
            if tolerance is not None:
                regression_ok = regression_ok and all(
                    new["losses"] <= old["losses"] + tolerance
                    for opponent, (new, old) in zip(OPPONENTS, pairs) if opponent != "boom"
                )
            gate = focused_holdout(directory, plan, selected, regression_ok)
        if regression_ok and (gate is None or gate["passed"]):
            deployable = selected
    return {"completed": completed, "scheduled": len(plan["jobs"]), "errors": errors, "rows": rows,
            "selected": selected, "deployable": deployable, "focus_gate": gate}


def boom_outcomes(directory, plan, splits):
    scores = defaultdict(dict)
    for index, item in enumerate(plan["jobs"]):
        if item["split"] not in splits or item["opponent"] != "boom" or not valid(directory, index):
            continue
        result = read(job(directory, index) / "result.json")
        fixture = (item["match"]["map"], item["match"]["seed"], item["side"])
        group = scores[(item["split"], item["candidate"])]
        if fixture in group:
            raise ValueError(f"Duplicate fixture: {fixture} in {item['split']}")
        group[fixture] = (1 if result["winner"] == item["side"] else -1) if result["outcome"] == "win" else 0
    return scores


def paired_boom_margin(candidate, reference):
    if not reference or candidate.keys() != reference.keys():
        return None
    by_map, by_side = Counter(), Counter()
    for fixture, old in reference.items():
        gain = int(candidate[fixture] == 1) - int(old == 1)
        by_map[fixture[0]] += gain
        by_side[fixture[2]] += gain
    return {"matches_per_policy": len(reference), "win_gain": sum(by_map.values()),
            "loss_change": sum(value == -1 for value in candidate.values()) - sum(
                value == -1 for value in reference.values()),
            "wins_by_map_delta": dict(by_map), "wins_by_side_delta": [by_side[side] for side in (0, 1)]}


def focused_holdout(directory, plan, selected, regression_ok):
    focus = plan["boom_focus"]
    splits = ("holdout", "late-game")
    scores = boom_outcomes(directory, plan, splits)
    comparisons = {}
    for split in splits:
        margin = paired_boom_margin(scores[(split, selected)], scores[(split, plan["champion"])])
        if margin is None:
            comparisons[split] = {"passed": False, "reason": "missing paired results"}
            continue
        fraction = margin["win_gain"] / margin["matches_per_policy"]
        improved_maps = sum(gain > 0 for gain in margin["wins_by_map_delta"].values())
        passed = (fraction >= focus["win_gain_fraction"] and margin["loss_change"] <= 0
                  and improved_maps >= focus["improved_maps"] and min(margin["wins_by_side_delta"]) > 0)
        comparisons[split] = {**margin, "win_gain_fraction": fraction,
                              "improved_maps": improved_maps, "passed": passed}
    return {"passed": regression_ok and all(row["passed"] for row in comparisons.values()),
            "regression_ok": regression_ok, "thresholds": focus, "comparisons": comparisons}


def select_policy(directory, plan):
    if plan.get("boom_focus"):
        splits = ("development", "development-late")
        scores = boom_outcomes(directory, plan, splits)
        champion = plan["champion"]
        changes = []
        for candidate in {item["candidate"] for item in plan["jobs"]} - {champion}:
            margins = [paired_boom_margin(scores[(split, candidate)], scores[(split, champion)])
                       for split in splits]
            if any(margin is None or margin["win_gain"] <= 0 for margin in margins):
                continue
            gains = [margin["win_gain"] for margin in margins]
            losses = sum(margin["loss_change"] for margin in margins)
            changes.append((min(gains), sum(gains), -losses, candidate))
        return max(changes)[-1] if changes else champion
    scores = defaultdict(dict)
    for index, item in enumerate(plan["jobs"]):
        if item["split"] != "development" or not valid(directory, index):
            continue
        result = read(job(directory, index) / "result.json")
        fixture = (item["match"]["map"], item["opponent"], item["match"]["seed"], item["side"])
        scores[item["candidate"]][fixture] = (
            int(result["winner"] == item["side"]) if result["outcome"] == "win" else 0
        )
    champion = plan["champion"]
    reference = scores[champion]
    changes = []
    for candidate, data in scores.items():
        # Promote only on a complete common schedule, with no regression by opponent.
        if candidate == champion or not reference or data.keys() != reference.keys():
            continue
        deltas = {opponent: sum(data[key] - reference[key] for key in reference if key[1] == opponent)
                  for opponent in OPPONENTS}
        if min(deltas.values()) >= 0 and sum(deltas.values()) > 0:
            changes.append((sum(deltas.values()), deltas["boom"], candidate))
    return max(changes)[-1] if changes else champion


def queue_holdout(plan):
    plan["selected"] = plan["selected"] if plan.get("selected") else plan["champion"]
    policies = list(dict.fromkeys((plan["selected"], plan["champion"])))
    focus = plan.get("boom_focus")
    late_seeds = plan["holdout_seeds"] if focus else plan["holdout_seeds"][:1]
    peace_seconds = focus["warmup_seconds"] if focus else min(480, plan["seconds"] // 3)
    for name in plan["holdout"]:
        for opponent in OPPONENTS:
            for seed in plan["holdout_seeds"]:
                for side in (0, 1):
                    for candidate in policies:
                        sides = (candidate, opponent) if side == 0 else (opponent, candidate)
                        plan["jobs"].append({"candidate": candidate, "opponent": opponent, "side": side,
                                             "split": "holdout", "match": spec(name, *sides, seed, plan["seconds"])})
        for seed in late_seeds:
            for side in (0, 1):
                for candidate in policies:
                    sides = (candidate, "boom") if side == 0 else ("boom", candidate)
                    plan["jobs"].append({"candidate": candidate, "opponent": "boom", "side": side, "split": "late-game",
                                         "match": spec(name, *sides, seed, plan["seconds"], peace_seconds=peace_seconds)})


@contextmanager
def coordinator_lock(directory):
    directory.mkdir(parents=True, exist_ok=True)
    with (directory / "coordinator.lock").open("a+b") as handle:
        if handle.tell() == 0:
            handle.write(b"\x00")
            handle.flush()
        handle.seek(0)
        try:
            if os.name == "nt":
                import msvcrt

                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl

                fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error:
            raise RuntimeError(f"Another coordinator owns {directory}") from error
        yield


def dispatch(directory, plan, workers, deadline, skip_errors=False):
    pending = iter((index, item) for index, item in enumerate(plan["jobs"])
                   if not valid(directory, index)
                   and not (skip_errors and (job(directory, index) / "result.json").is_file()))
    active = set()
    with ThreadPoolExecutor(max_workers=workers) as pool:
        while True:
            while (len(active) < workers and time.monotonic() < deadline
                   and not (directory / "stop.request").exists()):
                entry = next(pending, None)
                if entry is None:
                    break
                index, item = entry
                active.add(pool.submit(run_match, item["match"], job(directory, index)))
            if not active:
                break
            done, active = wait(active, return_when=FIRST_COMPLETED)
            for future in done:
                future.result()
            write(directory / "summary.json", summarize(directory, plan))


def train(directory, config_path, workers, hours, resume):
    with coordinator_lock(directory):
        plan_file = directory / "plan.json"
        if resume:
            plan = read(plan_file)
            if plan["fingerprint"] != engine_fingerprint():
                raise RuntimeError("Engine or dependency fingerprint changed. Start a new run.")
        else:
            if plan_file.exists():
                raise RuntimeError("This run already exists. Use resume or a new --run name.")
            config = read(config_path or ROOT / "training.json")
            champion = config.get("champion", BASE) if config_path else default_policy()
            plan = make_plan(config, hours * 3600, champion)
        (directory / "stop.request").unlink(missing_ok=True)
        started = time.monotonic()
        deadline = started + (hours * 3600 if resume else plan["budget"])
        write(plan_file, plan)
        write(directory / "status.json", {"state": "running", "pid": os.getpid()})
        try:
            dispatch(directory, plan, workers, deadline)
            if not plan.get("selected") and all(valid(directory, i) for i in range(len(plan["jobs"]))):
                plan["selected"] = select_policy(directory, plan)
                queue_holdout(plan)
                write(plan_file, plan)
                dispatch(directory, plan, workers, deadline, skip_errors=True)
        finally:
            summary = summarize(directory, plan)
            state = "complete" if summary["completed"] == summary["scheduled"] else "paused"
            write(directory / "summary.json", summary)
            write(directory / "status.json", {"state": state, "last_session_seconds": round(time.monotonic() - started, 2)})
        return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    check = sub.add_parser("check")
    check.add_argument("--seconds", type=int, default=120)
    match = sub.add_parser("match")
    match.add_argument("--map", required=True)
    match.add_argument("--left", default=default_policy())
    match.add_argument("--right", default="impossible")
    match.add_argument("--seed", type=int, default=7)
    match.add_argument("--seconds", type=int, help="Optional observation window, not a natural result")
    match.add_argument("--peace-seconds", type=int, default=0)
    match.add_argument("--income", type=float, default=1.0, help="Native room income multiplier for both sides")
    match.add_argument("--run", default=None)
    for name in ("train", "resume"):
        command = sub.add_parser(name)
        command.add_argument("--run", required=True)
        command.add_argument("--config", type=Path)
        command.add_argument("--workers", type=int, choices=range(1, 9), default=4)
        command.add_argument("--hours", type=float, default=8)
    for name in ("status", "stop"):
        sub.add_parser(name).add_argument("--run", required=True)
    replay = sub.add_parser("verify-replay")
    replay.add_argument("--run", required=True)
    replay.add_argument("--match", type=int, help="Match index within a batch")
    replay_modes = replay.add_mutually_exclusive_group()
    replay_modes.add_argument("--air-timing", action="store_true", help="Audit opening air milestones from the replay")
    replay_modes.add_argument("--siege-timing", action="store_true", help="Audit artillery, vision and cannon HP from the replay")
    replay_modes.add_argument("--approach-timing", action="store_true", help="Audit sight, movement groups and tower range from the replay")
    options = parser.parse_args()
    run_name = getattr(options, "run", None) or f"{options.command}-{time.time_ns()}"
    if not run_name or any(not (c.isascii() and (c.isalnum() or c in "-_")) for c in run_name):
        parser.error("--run must contain only ASCII letters, numbers, dashes or underscores")
    if (getattr(options, "seconds", None) is not None and options.seconds <= 0) or getattr(options, "hours", 1) <= 0:
        parser.error("duration must be positive")
    if options.command == "match" and options.seconds is None and options.peace_seconds:
        parser.error("--peace-seconds requires an explicit diagnostic --seconds window")
    if options.command == "match" and not 0.1 <= options.income <= 100:
        parser.error("--income must be between 0.1 and 100")
    directory = RUNS / run_name
    if options.command in ("train", "resume"):
        result = train(directory, options.config, options.workers, options.hours, options.command == "resume")
    elif options.command == "status":
        result = {"state": read(directory / "status.json"), "results": summarize(directory, read(directory / "plan.json"))}
    elif options.command == "stop":
        if not (directory / "plan.json").is_file():
            parser.error("unknown training run")
        (directory / "stop.request").touch()
        result = {"state": "stop requested"}
    elif options.command == "verify-replay":
        match_index = options.match
        if match_index is not None:
            if match_index < 0:
                parser.error("--match requires a non-negative match index")
            directory = job(directory, match_index)
        recorded = read(directory / "result.json")
        if recorded["status"] != "valid":
            parser.error("The match has no valid recorded result")
        success = verify_replay(directory, recorded, audit_air=options.air_timing, audit_siege=options.siege_timing,
                                audit_approach=options.approach_timing)
        result = {"status": "valid" if success else "error", "replay": recorded["replay"],
                  "replay_verified": success}
    else:
        with coordinator_lock(directory):
            if (directory / "match.json").exists():
                parser.error("match run exists. Use a different --run name.")
            if options.command == "check":
                result = run_match(spec(read(ROOT / "training.json")["development"][0],
                                        default_policy(), "rush", 7, options.seconds), directory)
                if result["status"] == "valid":
                    result["replay_verified"] = verify_replay(directory, result)
                    if not result["replay_verified"]:
                        result.update(status="error", reason="Replay was not verified by the native reader")
                    elif any(end <= start for start, end in zip(result["start_units"], result["peak_units"])):
                        result.update(status="error", reason="One side did not produce any units")
                    write(directory / "result.json", result)
            else:
                result = run_match(spec(options.map, options.left, options.right, options.seed, options.seconds,
                                        peace_seconds=options.peace_seconds, income=options.income), directory)
                if options.seconds is None and result["status"] == "valid":
                    result["replay_verified"] = verify_replay(directory, result)
                    if not result["replay_verified"]:
                        result.update(status="error", reason="The native verdict replay could not be verified")
                    write(directory / "result.json", result)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 130 if result.get("status") == "stopped" else int(result.get("status") == "error")


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError) as error:
        sys.exit(str(error))
