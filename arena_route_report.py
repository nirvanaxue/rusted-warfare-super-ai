"""Native replay terrain diagnosis, separate from any competitive score."""
import argparse
from pathlib import Path
import re
import json

import arena


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run",required=True)
    parser.add_argument("--income",type=float,default=2.5)
    parser.add_argument("--label",choices=("loss","win"),default="loss")
    opt=parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",opt.run):parser.error("unsafe run")
    run=(arena.RUNS/opt.run).resolve()
    data=arena.read(run/"duel-results.json")
    picked={}
    for idx,row in enumerate(data["matches"]):
        spec=row["spec"]
        if row["label"]==opt.label and spec.get("income",1)==opt.income and row["verified_replay"]:
            picked.setdefault(spec["map"],(idx,row))
    output={"run":opt.run,"purpose":"diagnostic first available requested outcome per map",
            "engine_unchanged":arena.engine_fingerprint()==data["engine"],"maps":[]}
    with arena.coordinator_lock(arena.ROOT/".local"):
        for map_name,(idx,row) in picked.items():
            dir_=run/f"match-{idx:04}"
            datum={"map":map_name,"match":idx,"candidate_side":row["side"],"seed":row["spec"]["seed"],
                   "label":row["label"],"income":opt.income}
            if arena.verify_replay(dir_,row["result"],audit_approach=True):
                out=arena.read(dir_/"replay-approach.json")
                datum["terrain"]=out["terrain"]
                datum["sample_ticks"]=out["sample_ticks"]
            else:
                datum["error"]="current native replay reader did not verify diagnostic"
            output["maps"].append(datum)
    print(json.dumps(output,ensure_ascii=False,indent=2))
    return int(any("error" in a for a in output["maps"]))


if __name__=="__main__":
    raise SystemExit(main())
