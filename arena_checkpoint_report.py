"""Durably retain checked rows from a native batch without claiming missing matches."""
import argparse
from collections import Counter
import re
from pathlib import Path
import arena


def build(plan, partial):
    planned=plan["plan"]
    indexes=partial["completed"]
    rows=partial["rows"]
    if plan["engine"]!=partial["engine"] or partial["expected"]!=len(planned):
        raise ValueError("partial batch does not match the frozen plan")
    if len(indexes)!=len(rows) or len(set(indexes))!=len(indexes) or any(i<0 or i>=len(planned) for i in indexes):
        raise ValueError("wrong result slot list")
    found={}
    for i,row in zip(indexes,rows):
        if any(row.get(key)!=planned[i].get(key) for key in ("opponent","challenger","side","spec")):
            raise ValueError(f"mismatched paired condition for slot {i}")
        found[i]=row
    blocks={}
    for i,x in enumerate(planned):
        spec=x["spec"]
        key=(x["opponent"],spec["map"],spec["seed"],spec.get("income",1))
        blocks.setdefault(key,[]).append(i)
    spans=[]
    for key, ids in blocks.items():
        seen=[i for i in ids if i in found]
        native=[i for i in seen if found[i]["verified_replay"] and found[i]["label"] in {"win","loss","draw"}]
        spans.append({"case":key,"slots":ids,"observed_slots":seen,"verified_native_slots":native,
                      "native_block_complete":len(native)==len(ids)})
    def brief(row):
        r=row["result"]
        fields=("start_credits","ticks","status","winner","outcome","fog","wall_seconds")
        return {**{k:row[k] for k in ("challenger","opponent","side","spec","label","verified_replay",
                                      "replay_sha256","replay_verification_detail")},
                "native":{k:r.get(k) for k in fields if k in r}}
    return {"stage":"partial_checkpoint" if len(found)<len(planned) else "all_slots_observed",
            "engine":plan["engine"],"source":plan.get("engine_source_attestation"),
            "config_sha256":plan["config_sha256"],"launch_head":plan["head"],
            "project_deadline":plan.get("project_deadline"),
            "planned_count":len(planned),"observed_count":len(found),
            "not_observed":sorted(set(range(len(planned)))-set(found)),
            "coverage":spans,
            "labels_of_observed_only":Counter(r["label"] for r in found.values()),
            "rows":[{"index":i,**brief(found[i])} for i in sorted(found)]}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", required=True)
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",args.run):
        p.error("invalid run")
    root=arena.RUNS/args.run
    obj=build(arena.read(root/"duel-plan.json"),arena.read(root/"duel-partial.json"))
    arena.write(args.out,obj)


if __name__=="__main__":
    main()
