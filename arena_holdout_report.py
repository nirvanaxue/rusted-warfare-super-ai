"""Report paired holdout coverage and scores; unknown is never a defeat."""
from collections import defaultdict
from pathlib import Path
import argparse
import json
import re

from arena_duel import check_engine_contract, classify

SCORES = {"win": 1.0, "loss": 0.0, "draw": .5}


def normalize(rows, plan):
    result = defaultdict(dict)
    for row in rows:
        spec = row["spec"]
        key = (row["challenger"], row["opponent"], spec["map"], spec.get("income", 1), spec["seed"])
        if row["side"] in result[key]:
            raise ValueError("duplicate result for a matched side")
        result[key][row["side"]] = row["label"]
    expect = defaultdict(set)
    for row in plan:
        spec = row["spec"]
        key = (row["challenger"], row["opponent"], spec["map"], spec.get("income", 1), spec["seed"])
        if row["side"] in expect[key]:
            raise ValueError("duplicate condition in frozen plan")
        expect[key].add(row["side"])
    if any(sides != {0, 1} for sides in expect.values()) or result.keys() - expect.keys():
        raise ValueError("manifest/results do not represent the same paired experiment")
    return {k: [SCORES.get(result[k].get(s)) for s in (0, 1)] for k in expect}


def verify_rows(rows, plan):
    by_key={(r["challenger"],r["opponent"],r["side"],json.dumps(r["spec"],sort_keys=True)) for r in plan}
    for row in rows:
        key=(row["challenger"],row["opponent"],row["side"],json.dumps(row["spec"],sort_keys=True))
        if key not in by_key:
            raise ValueError("result settings differ from the frozen match")
        verified=row.get("verified_replay") is True
        if verified and not re.fullmatch(r"[0-9a-f]{64}",str(row.get("replay_sha256"))):
            raise ValueError("verified row has no native replay hash")
        evidence=verified and check_engine_contract(row["spec"],row["result"])
        if row["label"] != classify(row["result"],row["side"],evidence):
            raise ValueError("label contradicts engine verdict or replay evidence")


def report(rows, plan):
    blocks = normalize(rows, plan)
    by = defaultdict(list)
    for (agent, opp, map_path, income, seed), block in blocks.items():
        by[(agent, opp, None, None)].append(block)
        by[(agent, opp, map_path, None)].append(block)
        by[(agent, opp, None, income)].append(block)
        by[(agent, opp, map_path, income)].append(block)
    out = []
    for (a, o, m, i), bs in by.items():
        resolved = [sum(bb)/2 for bb in bs if None not in bb]
        known = sum(s for bb in bs for s in bb if s is not None)
        unknown = sum(s is None for bb in bs for s in bb)
        out.append({"candidate": a, "opponent": o, "map": m, "income": i,
                    "complete_pairs": len(resolved), "planned_pairs": len(bs),
                    "pair_coverage": round(len(resolved)/len(bs),4),
                    "complete_pair_score": round(sum(resolved)/len(resolved),4) if resolved else None,
                    "all_matches_worst_case": round(known/(2*len(bs)),4),
                    "all_matches_best_case": round((known+unknown)/(2*len(bs)),4)})
    return out


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("run", type=Path)
    a = p.parse_args()
    metadata = json.loads((a.run/"duel-plan.json").read_text())
    chosen = a.run/"duel-results.json"
    final = chosen.is_file()
    data=json.loads((chosen if final else a.run/"duel-partial.json").read_text())
    if data["head"] != metadata["head"] or data["engine"] != metadata["engine"]:
        raise SystemExit("result/manifest hash mismatch")
    rows=data["matches"] if final else data["rows"]
    verify_rows(rows,metadata["plan"])
    if final and len(rows)!=len(metadata["plan"]):
        raise SystemExit("terminal batch dropped planned games")
    print(json.dumps({"split":metadata["split"],"head":metadata["head"],"is_terminal_batch":final,
                      "results":report(rows,metadata["plan"])},
                     ensure_ascii=False,indent=2))
