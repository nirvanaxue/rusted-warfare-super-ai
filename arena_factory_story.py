"""Trace sampled factory lifetimes from an already verified native replay."""
from collections import defaultdict
import json
from pathlib import Path
import sys


def analyze(trace, side):
    samples = defaultdict(list)
    for frame in trace:
        for factory in frame["teams"][side]["factory_trace"]:
            samples[factory["id"]].append({"tick": frame["tick"], **factory})
    facts = []
    for id_, rows in sorted(samples.items()):
        building = [r for r in rows if r["progress"] < 1]
        step = [b for a, b in zip(rows, rows[1:]) if a["progress"] == b["progress"] < 1]
        facts.append({"id": id_, "type": rows[0]["type"], "first_sample_tick": rows[0]["tick"],
                      "last_sample_tick": rows[-1]["tick"],
                      "completed_at_sample_tick": next((r["tick"] for r in rows if r["progress"] >= 1), None),
                      "max_progress": max(r["progress"] for r in rows),
                      "building_samples": len(building),
                      "same_progress_intervals": len(step),
                      "same_progress_without_any_order_linked_worker": sum(r["assigned_workers"] == 0 for r in step),
                      "same_progress_with_nearest_worker_over_150_or_absent":
                          sum(r.get("nearest_worker_distance", float("inf")) > 150 for r in step),
                      "at_least_one_damaged_sample": any(r["hp_fraction"] < .99 for r in rows)})
    return facts


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[2] not in ("0", "1"):
        raise SystemExit("usage: arena_factory_story.py VERIFIED_REPLAY_TRACE SIDE")
    data = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    print(json.dumps(analyze(data, int(sys.argv[2])), ensure_ascii=False, indent=2))
