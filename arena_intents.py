"""Extract accepted air-guard command intents from one completed native batch.

These log records are NOT built units, shots, or an engine verdict.
"""
from __future__ import annotations

import argparse
from collections import Counter
import json
import re

import arena

LINE = re.compile(r"RWAI_AIRGUARD team=(\d+) tick=(\d+) order=([a-z_]+) threat=(\d+)")


def extract(path, seat):
    commands = []
    if path.is_file():
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            match = LINE.search(line)
            if match and int(match[1]) == seat:
                commands.append((int(match[2]), match[3], int(match[4])))
    return {
        "log_present": path.is_file(),
        "first_accepted_order": commands[0] if commands else None,
        "accepted_orders": dict(Counter(row[1] for row in commands)),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", required=True)
    opt = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+", opt.run):
        parser.error("invalid run")
    root = arena.RUNS / opt.run
    bench = arena.read(root / "duel-results.json")
    report = [
        {
            "match": i, "policy": row["challenger"], "case": row["spec"],
            "label": row["label"], **extract(root / f"match-{i:04d}" / "engine.log", row["side"]),
        }
        for i, row in enumerate(bench["matches"])
        if row["challenger"] != "arena-amphibious"
    ]
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
