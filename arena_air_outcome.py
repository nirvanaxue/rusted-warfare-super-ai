"""Audit actual air-related damage and removals in selected native replays."""
import argparse
import json
import re
import arena


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", required=True)
    p.add_argument("--match", type=int, action="append", required=True)
    args=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",args.run) or any(x<0 for x in args.match):
        p.error("invalid run or match index")
    root=arena.RUNS/args.run
    rows=arena.read(root/"duel-results.json")["matches"]
    if any(x>=len(rows) for x in args.match):
        p.error("match does not exist")
    out=[]
    with arena.coordinator_lock(arena.ROOT/".local"):
        for index in args.match:
            row=rows[index]
            item={k:row[k] for k in ("challenger","opponent","side","spec","label")}
            item["index"]=index
            directory=root/f"match-{index:04d}"
            if row["verified_replay"] and arena.verify_replay(directory,row["result"],audit_air_outcome=True):
                item["evidence"]=arena.read(directory/"replay-air-outcome.json")
            else:
                item["error"]="native replay not verified"
            out.append(item)
    print(json.dumps(out,ensure_ascii=False,indent=2))
    return int(any("error" in row for row in out))


if __name__=="__main__":
    raise SystemExit(main())
