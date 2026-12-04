"""Matched policy ablation, keeping every map, seat, seed and income in the comparison."""
from collections import Counter, defaultdict
import argparse
import json
from pathlib import Path

SCORE={"win":1,"draw":.5,"loss":0}


def contrast(rows, baseline, candidate, opponent):
    observations=defaultdict(dict)
    for m in rows:
        if m["opponent"]!=opponent or m["challenger"] not in (baseline,candidate):continue
        s=m["spec"]
        key=(s["map"],s.get("income",1),s["seed"],m["side"])
        slot=observations[key]
        if m["challenger"] in slot:raise ValueError("duplicate result in matched condition")
        slot[m["challenger"]]=m["label"]
    transitions=Counter()
    seat_rows=[]
    blocks=defaultdict(list)
    for (m,i,s,side), labels in sorted(observations.items()):
        before=labels.get(baseline,"missing")
        after=labels.get(candidate,"missing")
        score=None if before not in SCORE or after not in SCORE else SCORE[after]-SCORE[before]
        transitions[f"{before}->{after}"]+=1
        blocks[(m,i,s)].append(score)
        seat_rows.append({"map":m,"income":i,"seed":s,"side":side,"baseline":before,"candidate":after,
                          "delta":score})
    block_rows=[]
    for (m,i,s), values in blocks.items():
        complete=len(values)==2 and None not in values
        block_rows.append({"map":m,"income":i,"seed":s,"two_seats_complete":complete,
                           "mean_delta":sum(values)/2 if complete else None})
    return {"candidate":candidate,"baseline":baseline,"opponent":opponent,
            "paired_seat_transitions":dict(transitions),
            "planned_blocks":len(block_rows),"paired_blocks":block_rows,"seats":seat_rows}


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports",nargs="+",type=Path)
    parser.add_argument("--candidate",required=True)
    parser.add_argument("--baseline",required=True)
    parser.add_argument("--opponent",required=True)
    opts=parser.parse_args()
    all_rows=[row for path in opts.reports for row in json.loads(path.read_text())["matches"]]
    result=contrast(all_rows,opts.baseline,opts.candidate,opts.opponent)
    if not result["planned_blocks"]:raise SystemExit("no equivalent outcomes found")
    print(json.dumps(result,ensure_ascii=False,indent=2))
