"""Run paired real-engine matches with explicit evidence; never score a timeout."""
from __future__ import annotations

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
from datetime import datetime
import json
import math
from pathlib import Path
import re
import subprocess
import time
import uuid

import arena


def pairs(config, name, candidates, opponents, incomes, seeds, seconds, wall_seconds):
    for challenger in candidates:
        for opponent in opponents:
            if challenger == opponent:
                continue
            for map_path in config[name]:
                for seed in seeds:
                    for income in incomes:
                        for side in (0, 1):
                            policies = [challenger, opponent] if side == 0 else [opponent, challenger]
                            spec = arena.spec(map_path, *policies, seed, seconds, income=income)
                            spec["wall_seconds"] = wall_seconds
                            yield {"challenger": challenger, "opponent": opponent, "side": side, "spec": spec}


def interleave_conditions(plan):
    """Schedule identical map/seat conditions together across challengers."""
    by_condition = {}
    for entry in plan:
        spec = entry["spec"]
        key = (entry["opponent"], spec["map"], spec["seed"], spec.get("income", 1))
        by_condition.setdefault(key, []).append(entry)
    return [entry for group in by_condition.values() for entry in group]


def balanced_prefix(plan):
    """Round-robin full mirrored blocks across map/opponent strata."""
    by_condition={}
    for entry in plan:
        s=entry["spec"]
        key=(entry["opponent"],s["map"],s["seed"],s.get("income",1))
        by_condition.setdefault(key,[]).append(entry)
    strata={}
    for key, block in by_condition.items():
        strata.setdefault(key[:2],[]).append(block)
    result=[]
    for layer in range(max((len(q) for q in strata.values()),default=0)):
        for queue in strata.values():
            if layer<len(queue):
                result.extend(queue[layer])
    return result


def execution_fingerprint():
    fingerprint = hashlib.sha256()
    for path in (arena.ROOT / "arena.py", Path(__file__).resolve()):
        fingerprint.update(path.name.encode("utf-8"))
        fingerprint.update(path.read_bytes())
    return fingerprint.hexdigest()


def resume_rows(directory, plan):
    """Trust only immutable finished rows with their original replay bytes."""
    completed = {}
    pending = []
    for index, entry in enumerate(plan):
        work = directory / f"match-{index:04d}"
        record = work / "duel-row.json"
        if not record.is_file():
            if work.exists():
                pending.append(work)
            continue
        row = arena.read(record)
        if any(row.get(k) != v for k, v in entry.items()) or row.get("label") not in (
                "win", "loss", "draw", "timeout", "invalid"):
            raise ValueError(f"Saved row no longer matches slot {index}")
        if row.get("verified_replay") or row.get("replay_sha256"):
            rel = Path(row["result"]["replay"])
            replay = (work / rel).resolve()
            if not replay.is_relative_to(work.resolve()) or not replay.is_file():
                raise ValueError(f"Original replay missing for slot {index}")
            with replay.open("rb") as stream:
                if hashlib.file_digest(stream, "sha256").hexdigest() != row["replay_sha256"]:
                    raise ValueError(f"Original replay bytes changed for slot {index}")
        completed[index] = row
    # Keep interrupted runs out of the eventual replay directory, but preserve
    # their incomplete raw files for diagnosis. Never rewrite completed rows.
    if pending:
        archive = directory / "interrupted" / uuid.uuid4().hex
        archive.mkdir(parents=True, exist_ok=False)
        for work in pending:
            work.rename(archive / work.name)
    return completed


def classify(result, challenger_side, replay_ok):
    if result.get("status") != "valid" or not replay_ok:
        return "invalid"
    if result.get("outcome") == "win" and result.get("winner") in (0, 1):
        return "win" if result["winner"] == challenger_side else "loss"
    if result.get("outcome") in ("timeout", "draw"):
        return result["outcome"]
    return "invalid"


def check_engine_contract(spec, result):
    """Verify actual runtime settings instead of trusting only requested settings."""
    if result.get("status") != "valid":
        return False
    credits = result.get("start_credits")
    if not isinstance(credits, list) or len(credits) != 2 or credits[0] != credits[1]:
        return False
    try:
        return (result.get("seed") == spec["seed"] and result.get("map") == spec["map"]
                and result.get("fog") == "line-of-sight" and result.get("peace_seconds") == 0
                and result.get("role_fixture") is None
                and math.isclose(float(result["income"]), spec.get("income", 1), rel_tol=1e-6)
                and (spec["seconds"] is not None or result.get("termination") == "native"))
    except (KeyError, TypeError, ValueError):
        return False


def verification_detail(directory, result, verified):
    if verified:
        return {"state":"verified"}
    if result.get("status")!="valid":
        return {"state":"no_native_result","reason":result.get("reason")}
    log=directory/"replay-check.log"
    if not log.is_file():
        return {"state":"verify_log_missing"}
    mismatch=False
    with log.open(encoding="utf-8",errors="replace") as stream:
        for line in stream:
            if "checksums don't match" in line or "This replay might be out of sync" in line:
                mismatch=True
            if mismatch:
                frame=re.search(r"frameNumber:(\d+)",line)
                if frame:
                    return {"state":"checksum_divergence","first_mismatch_tick":int(frame[1])}
    return {"state":"checksum_divergence" if mismatch else "native_reader_rejected"}


def remaining_wall_budget(spec, deadline, now=None):
    if deadline is None:
        return spec["wall_seconds"]
    left=deadline-(time.time() if now is None else now)
    return min(spec["wall_seconds"],max(0,left))


def execute(directory, entry, deadline=None):
    spec = entry["spec"]
    budget=remaining_wall_budget(spec,deadline)
    if budget<2:
        return {**entry,"result":{"status":"not_started","reason":"project cutoff before match start"},
                "verified_replay":False,"engine_contract":False,"replay_sha256":None,
                "replay_verification_detail":{"state":"not_started_before_cutoff"},
                "actual_wall_guard_seconds":0,"label":"invalid"}
    result = arena.run_match({**spec,"wall_seconds":budget}, directory)
    verified = False
    digest = None
    contract = check_engine_contract(spec, result)
    if result["status"] == "valid":
        try:
            verified = arena.verify_replay(directory, result)
            with (directory / result["replay"]).open("rb") as raw:
                digest = hashlib.file_digest(raw, "sha256").hexdigest()
        except (OSError, ValueError, subprocess.TimeoutExpired) as exc:
            result["replay_error"] = str(exc)
    return {**entry, "result": result, "verified_replay": verified, "engine_contract": contract,
            "replay_verification_detail": verification_detail(directory,result,verified),
            "actual_wall_guard_seconds":budget,
            "replay_sha256": digest, "label": classify(result, entry["side"], verified and contract)}


def summarize(rows):
    groups, blocks = {}, {}
    for row in rows:
        key = (row["challenger"], row["opponent"])
        groups.setdefault(key, Counter())[row["label"]] += 1
        s = row["spec"]
        key = (*key, s["map"], s["seed"], s.get("income", 1))
        blocks.setdefault(key, {})[row["side"]] = row["label"]
    complete = Counter()
    patterns = {}
    for key, sides in blocks.items():
        label = "unresolved"
        if set(sides) == {0, 1} and not {"invalid", "timeout"}.intersection(sides.values()):
            complete[key[:2]] += 1
            a, b = sorted(sides.values())
            label = f"{a}+{b}"
        patterns.setdefault(key[:2], Counter())[label] += 1
    return [{"challenger": a, "opponent": b, "matched_blocks_with_two_verdicts": complete[a, b],
             "pair_patterns": dict(sorted(patterns[a, b].items())),
             **{k: counter[k] for k in ("win", "loss", "draw", "timeout", "invalid")}}
            for (a, b), counter in groups.items()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", required=True)
    parser.add_argument("--config", type=Path, default=arena.ROOT/"training.json",
                        help="A frozen map/seed split manifest")
    parser.add_argument("--split", choices=("development", "holdout"), default="development")
    parser.add_argument("--candidate", action="append", required=True)
    parser.add_argument("--opponent", action="append", required=True)
    parser.add_argument("--income", action="append", type=float)
    parser.add_argument("--seed", action="append", type=int)
    parser.add_argument("--seconds", type=int, help="Diagnostic cap; omit for native verdicts")
    parser.add_argument("--wall-seconds", type=int, default=300)
    parser.add_argument("--deadline",help="Optional timezone-qualified absolute cutoff for simulation, not game scoring")
    parser.add_argument("--workers", type=int, choices=(1, 2, 3, 4), default=2)
    parser.add_argument("--progress-audit", action="store_true", help="Log read-only native snapshots before an external cutoff")
    parser.add_argument("--interleave", action="store_true", help="Compare arms within each condition before starting the next")
    parser.add_argument("--balanced-prefix", action="store_true",
                        help="Keep each mirrored block intact and round-robin map/opponent strata before the next layer")
    parser.add_argument("--resume", action="store_true", help="Resume an interrupted run with the exact plan, engine and harness")
    opt = parser.parse_args()
    deadline=None
    if opt.deadline:
        try:
            absolute=datetime.fromisoformat(opt.deadline.replace("Z","+00:00"))
            if not absolute.utcoffset() is None:
                deadline=absolute.timestamp()
            else:
                raise ValueError("timezone needed")
        except ValueError:
            parser.error("--deadline requires ISO-8601 with a timezone")
        if deadline <= time.time():
            parser.error("--deadline has already passed")
    if not re.fullmatch(r"[a-zA-Z0-9_-]+", opt.run):
        parser.error("unsafe run name")
    if opt.wall_seconds <= 0 or (opt.seconds is not None and not 0 < opt.seconds <= 7200):
        parser.error("invalid time limit")
    if opt.income and any(not 0.1 <= x <= 100 for x in opt.income):
        parser.error("invalid income")
    if opt.split == "holdout" and opt.seed:
        parser.error("holdout seeds are frozen")
    if any(len(set(x)) != len(x) for x in (opt.candidate, opt.opponent, opt.income or [], opt.seed or [])):
        parser.error("duplicate conditions")
    cfg = arena.read(opt.config)
    dev, hold = cfg["development"], cfg["holdout"]
    ds, hs = cfg["seeds"], cfg["holdout_seeds"]
    if not dev or not hold or not ds or not hs or set(dev)&set(hold) or set(ds)&set(hs):
        parser.error("development and held-out maps and seeds must be nonempty and disjoint")
    if any(len(set(x))!=len(x) for x in (dev,hold,ds,hs)):
        parser.error("duplicate maps or seeds in config")
    if opt.split == "development" and opt.seed and set(opt.seed)&set(hs):
        parser.error("do not use held-out seeds during development")
    seeds = cfg["holdout_seeds"] if opt.split == "holdout" else opt.seed or cfg["seeds"]
    plan = list(pairs(cfg, opt.split, opt.candidate, opt.opponent, opt.income or [1.0, 2.5],
                      seeds, opt.seconds, opt.wall_seconds))
    if not plan:
        parser.error("no eligible pairs")
    if opt.balanced_prefix:
        plan = balanced_prefix(plan)
    elif opt.interleave:
        plan = interleave_conditions(plan)
    if opt.progress_audit:
        for entry in plan:
            entry["spec"]["progress_audit"]=True
    # Same .local lock as the build; no rebuild can replace JARs during a batch.
    with arena.coordinator_lock(arena.ROOT / ".local"):
        directory = (arena.RUNS / opt.run).resolve()
        if not opt.resume:
            directory.mkdir(parents=True, exist_ok=False)
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=arena.ROOT, text=True).strip()
        with opt.config.open("rb") as cfg_file:
            config_hash = hashlib.file_digest(cfg_file,"sha256").hexdigest()
        engine=arena.engine_fingerprint()
        stamp_path=arena.ROOT/".local"/"engine-build-source.json"
        stamp=arena.read(stamp_path) if stamp_path.is_file() else None
        if stamp and stamp.get("engine")!=engine:
            stamp=None
        manifest = {"head": head, "engine": engine, "engine_source_attestation":stamp, "config_sha256": config_hash,
                    "split": opt.split, "plan": plan, "project_deadline": opt.deadline,
                    "harness_sha256": execution_fingerprint(), "interleave": opt.interleave,
                    "balanced_prefix": opt.balanced_prefix}
        done = {}
        if opt.resume:
            saved = arena.read(directory / "duel-plan.json")
            if any(saved.get(k) != v for k, v in manifest.items() if k!="head"):
                parser.error("run can only resume with the same frozen plan, engine, harness and deadline")
            if (directory / "duel-results.json").exists():
                parser.error("this run already has completed results; it will not be rerun")
            manifest = saved
            head = saved["head"]
            try:
                done = resume_rows(directory,plan)
            except (OSError, ValueError, KeyError) as error:
                parser.error(str(error))
        else:
            arena.write(directory / "duel-plan.json", manifest)
        with ThreadPoolExecutor(max_workers=opt.workers) as pool:
            fs = {pool.submit(execute, directory / f"match-{i:04d}", entry, deadline): i
                  for i, entry in enumerate(plan) if i not in done}
            for f in as_completed(fs):
                i = fs[f]
                row = f.result()
                done[i] = row
                arena.write(directory / f"match-{i:04d}" / "duel-row.json", row)
                arena.write(directory / "duel-partial.json", {
                    "head": head, "engine": manifest["engine"], "split": opt.split,
                    "expected": len(plan), "count": len(done), "completed": sorted(done),
                    "rows": [done[j] for j in sorted(done)],
                })
            rows = [done[i] for i in range(len(plan))]
        evidence = {**manifest, "plan": None, "summary": summarize(rows), "matches": rows}
        evidence.pop("plan")
        arena.write(directory / "duel-results.json", evidence)
        print(json.dumps(evidence["summary"], ensure_ascii=False))
        return int(any(row["label"] == "invalid" for row in rows))


if __name__ == "__main__":
    raise SystemExit(main())
