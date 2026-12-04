"""Bounded native developmental league with adaptive allocation of mirrored pairs."""
from __future__ import annotations
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from itertools import product
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time

import arena
from arena_duel import execute

UNKNOWN = {"invalid", "timeout"}


def bounds(rows):
    if not rows:
        return [0.0, 1.0]
    score = sum({"win": 1.0, "draw": .5, "loss": 0.0}.get(r["label"], 0) for r in rows)
    unknown = sum(r["label"] in UNKNOWN for r in rows)
    return [score / len(rows), (score + unknown) / len(rows)]


def next_cell(cells, played, limit):
    choices = [k for k in cells if len(played[k]) < limit]
    for k in choices:
        if not played[k]:
            return k
    depths = Counter()
    for (a, _), pairs in played.items():
        depths[a] += len(pairs)
    def priority(k):
        low, high = bounds([r for pair in played[k] for r in pair])
        return depths[k[0]], high, low, len(played[k]), cells.index(k)
    return min(choices, key=priority, default=None)


def summarize(cells, played):
    result = {}
    for a, b in cells:
        cases = played[a,b]
        rows = [r for pair in cases for r in pair]
        result.setdefault(a,{})[b] = {
            "pairs_attempted":len(cases),
            "complete_pairs":sum(not any(r["label"] in UNKNOWN for r in pair) for pair in cases),
            "counts":Counter(r["label"] for r in rows),
            "attempted_score_bounds":bounds(rows),
        }
    return {a: {"opponents": cells,
                "all_cells_sampled": all(x["pairs_attempted"] for x in cells.values()),
                "worst_cell_score_bounds": [min(x["attempted_score_bounds"][i] for x in cells.values())
                                            for i in (0,1)]}
            for a,cells in result.items()}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", required=True)
    p.add_argument("--config", type=Path, required=True)
    p.add_argument("--candidate", action="append", required=True)
    p.add_argument("--opponent", action="append", required=True)
    p.add_argument("--pairs", type=int, required=True)
    p.add_argument("--wall-seconds", type=int, default=115)
    p.add_argument("--deadline", required=True, help="Timezone-aware exclusive simulation cutoff")
    args=p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",args.run) or not 1<=args.pairs<=96 or args.wall_seconds<=0:
        p.error("invalid name, pair budget or wall guard")
    try:
        date=datetime.fromisoformat(args.deadline.replace("Z","+00:00"))
        if date.utcoffset() is None or date.timestamp()<=time.time():
            raise ValueError()
    except ValueError:
        p.error("invalid, naive or past deadline")
    cfg=arena.read(args.config)
    domains=(cfg["development"],cfg["holdout"],cfg["seeds"],cfg["holdout_seeds"],
             cfg["incomes"],args.candidate,args.opponent)
    if any(not a or len(set(a))!=len(a) for a in domains):
        p.error("missing or duplicate league choices")
    if set(cfg["development"])&set(cfg["holdout"]) or set(cfg["seeds"])&set(cfg["holdout_seeds"]):
        p.error("frozen holdout conditions must not leak into the league")
    if any(not 0.1<=x<=100 for x in cfg["incomes"]):
        p.error("invalid income")
    conditions=list(product(cfg["seeds"],cfg["incomes"],cfg["development"]))
    cells=[(a,b) for a,b in product(args.candidate,args.opponent) if a!=b]
    if not cells or args.pairs<len(cells):
        p.error("budget must cover all candidate-opponent cells")
    played={k:[] for k in cells}
    cutoff=date.timestamp()
    with arena.coordinator_lock(arena.ROOT/".local"):
        root=arena.RUNS/args.run
        root.mkdir(parents=True, exist_ok=False)
        plan={"mode":"development_league","engine":arena.engine_fingerprint(),
              "head":subprocess.check_output(["git","rev-parse","HEAD"],cwd=arena.ROOT,text=True).strip(),
              "config_sha256":hashlib.sha256(args.config.read_bytes()).hexdigest(),
              "cells":cells,"conditions_in_order":conditions,"pair_budget":args.pairs,
              "wall_seconds":args.wall_seconds,"project_deadline":args.deadline}
        arena.write(root/"league-plan.json",plan)
        decisions=[]
        with ThreadPoolExecutor(max_workers=2) as pool:
            for index in range(args.pairs):
                key=next_cell(cells,played,len(conditions))
                if key is None or cutoff-time.time()<3:
                    break
                a,b=key
                count=len(played[key])
                seed,income,map_path=conditions[count]
                reason="cover a new cell" if count==0 else "probe weak opponent with balanced candidate depth"
                decision={"index":index,"challenger":a,"opponent":b,"case":[seed,income,map_path],"reason":reason}
                arena.write(root/f"pair-{index:04d}.json", decision)
                work=[]
                for side in (0,1):
                    left,right=(a,b) if side==0 else (b,a)
                    entry={"challenger":a,"opponent":b,"side":side,
                           "spec":arena.spec(map_path,left,right,seed,None,wall_seconds=args.wall_seconds,income=income)}
                    work.append(pool.submit(execute,root/f"pair-{index:04d}-side-{side}",entry,cutoff))
                rows=[f.result() for f in work]
                for side,row in enumerate(rows):
                    arena.write(root/f"pair-{index:04d}-side-{side}"/"duel-row.json",row)
                played[key].append(rows)
                decisions.append({**decision,"rows":rows})
                arena.write(root/"league-partial.json",{**plan,"decisions":decisions,"summary":summarize(cells,played)})
        final={**plan,"decisions":decisions,"summary":summarize(cells,played)}
        arena.write(root/"league-result.json",final)
        print(json.dumps(final["summary"],ensure_ascii=False))
    return 0


if __name__=="__main__":
    raise SystemExit(main())
