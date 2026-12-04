"""Diagnostic only: start identical detachments in the real engine, flip sides, read native playback."""
import argparse
from pathlib import Path
import re

import arena
from arena_replay_insights import side_metrics


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run", required=True)
    p.add_argument("--map-index", type=int, choices=(0, 1), default=0)
    args = p.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]+", args.run):
        p.error("invalid run name")
    # Same .local lock as the build; no rebuild can replace JARs during a batch.
    with arena.coordinator_lock(arena.ROOT / ".local"):
        out = (arena.RUNS / args.run).resolve()
        out.mkdir(parents=True, exist_ok=False)
        m = arena.read(arena.ROOT / "training.json")["development"][args.map_index]
        policies = ["arena-cohort-drill", "arena-allocator-drill"]
        rows = []
        for side in (0, 1):
            spec = arena.spec(m, *(policies if side == 0 else policies[::-1]), 7, 45, wall_seconds=60)
            spec["role_fixture"] = "cohort-contact"
            d = out / str(side)
            result = arena.run_match(spec, d)
            row = {"fixture_only": True, "cohort_side": side, "spec": spec, "result": result}
            if result["status"] == "valid" and arena.verify_replay(d, result, trace=True):
                trace = arena.read(d / "replay-trace.json")
                row["verified_replay"] = True
                row["sides"] = [side_metrics(trace, s) for s in (0, 1)]
            else:
                row["verified_replay"] = False
            rows.append(row)
        f = out / "contact-diagnostic.json"
        arena.write(f, {"noncompetitive": True, "engine": arena.engine_fingerprint(), "rows": rows})
        print(f.name)
        return int(any(not r["verified_replay"] for r in rows))


if __name__ == "__main__":
    raise SystemExit(main())
