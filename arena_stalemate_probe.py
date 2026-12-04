"""Inspect previously wall-capped native cases, without altering their verdict."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
import json
import re
import time
import arena
from arena_duel import execute


def read_progress(path):
    if not path.exists():
        return []
    out=[]
    # A process interrupted during append may leave one incomplete row.
    for line in path.read_bytes().splitlines(keepends=True):
        if not line.endswith(b"\n"):
            break
        row=json.loads(line)
        if row.get("not_a_verdict") is not True:
            raise ValueError("Unexpected progress statement.")
        out.append(row)
    return out


def probe(directory, index, entry, deadline):
    opt={k:entry[k] for k in ("challenger","opponent","side")}
    opt["spec"]={**entry["spec"],"progress_audit":True}
    trial=execute(directory, opt, deadline)
    samples=read_progress(directory/"native-progress.jsonl")
    return {"source_index":index,"original_label":entry["label"],"probe":trial,"samples":samples}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--source",required=True)
    p.add_argument("--run",required=True)
    p.add_argument("--opponent")
    p.add_argument("--deadline",required=True)
    args=p.parse_args()
    if not all(re.fullmatch(r"[a-zA-Z0-9_-]+",x) for x in (args.source,args.run)):
        p.error("invalid run names")
    try:
        end=datetime.fromisoformat(args.deadline.replace("Z","+00:00"))
        if end.utcoffset() is None or end.timestamp()<=time.time()+2:
            raise ValueError()
    except ValueError:
        p.error("invalid project cutoff")
    rows=arena.read(arena.RUNS/args.source/"duel-results.json")["matches"]
    samples=[]
    used=set()
    for index, entry in enumerate(rows):
        if args.opponent and entry["opponent"]!=args.opponent:
            continue
        r=entry.get("replay_verification_detail",{})
        if r.get("state")!="no_native_result" or r.get("reason")!="wall-clock deadline exceeded":
            continue
        s=entry["spec"]
        key=(s["map"],s["seed"],s.get("income",1),entry["opponent"],entry["side"])
        if key not in used:
            used.add(key)
            samples.append((index,entry))
        if len(samples)>=2:
            break
    root=arena.RUNS/args.run
    with arena.coordinator_lock(arena.ROOT/".local"):
        root.mkdir(parents=True,exist_ok=False)
        jobs=[]
        with ThreadPoolExecutor(max_workers=2) as pool:
            for i,e in samples:
                jobs.append(pool.submit(probe, root/f"sample-{i:04d}",i,e,end.timestamp()))
            report={"diagnostic_only":True,"source_run":args.source,"project_deadline":args.deadline,
                    "selection_rule":"first two distinct originally wall-capped scenarios, no score reassignment",
                    "results":[f.result() for f in jobs]}
        arena.write(root/"stalemate-probe.json",report)
    print(json.dumps({"samples_per_case":[len(x["samples"]) for x in report["results"]]},ensure_ascii=False))
    return 0


if __name__=="__main__":
    raise SystemExit(main())
