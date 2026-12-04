"""Freeze independent hover-worker maps from public native terrain, not outcomes."""
import argparse
from pathlib import Path
import json
import arena


def select(report):
    if report.get("not_a_match_result") is not True or report.get("family")!="bridge":
        raise ValueError("expected the preregistered geometry-only bridge census")
    matched=[]
    for row in report["maps"]:
        markers=row.get("markers",[])
        if (len(markers)==2 and {x["side"] for x in markers}=={0,1}
            and all(x["flag"] is True and x["land"]<=1 for x in markers)):
            matched.append(row["map"])
    return matched[:2]


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--census",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    report=arena.read(args.census)
    holdout=select(report)
    development=arena.read(arena.ROOT/"training-island-bridge-dev.json")
    if set(development["development"])&set(holdout):
        p.error("a development map was included in the census")
    plan={**development,"holdout":holdout,"holdout_seeds":[2411],
          "selection_rule":"first two maps where both seats have land <= 1 and a true hover flag"}
    arena.write(args.out,plan)
    print(json.dumps({"selected":holdout},ensure_ascii=False))
    return int(not holdout)


if __name__=="__main__":
    raise SystemExit(main())
