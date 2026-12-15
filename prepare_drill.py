"""Prepare an offline two-player rehearsal from a verified RWX replay in runs/human."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

import arena
import replay_orders


def make_fixture(folder, side):
    review = folder / "review"
    if not arena.read(review / "replay.json")["native_verified"]:
        raise ValueError("Replay verification failed")
    frames = arena.read(review / "replay-trace.json")
    origin = next(team for team in frames[0]["teams"] if team["side"] == side)
    if "structures" not in origin:
        raise ValueError("Replay must be traced with rwai.auditBuildings=true")
    actors = {}
    for frame in frames:
        for team in frame["teams"]:
            for category in ("structures", "resource_sites", "army_trace", "worker_trace", "transports"):
                for unit in team[category]:
                    name = unit.get("type", "builder")
                    for family in ("extractor", "mechFactory"):
                        if name.startswith(family):
                            name = family
                    actors.setdefault(unit["id"], (name,unit["x"],unit["y"],team["side"]))
    ranks = {}
    rows = ["%g\t%g" % (origin["base_x"], origin["base_y"])]
    for key, (name,x,y,s) in sorted(actors.items()):
        rank = ranks.get((name,s),0)
        rows.append(f"role\t{key}\t{name}\t{rank}\t{x}\t{y}")
        ranks[name,s] = rank + 1
    unbound = set()
    for action in arena.read(folder/"issued-commands.json")["commands"]:
        if action["team"] != side:
            continue
        ids = action["unit_ids"]
        if not ids:
            continue
        unbound.update(i for i in ids if i not in actors)
        order = action.get("order", "rally" if "rally_point" in action else "action")
        x,y = action.get("waypoint",action.get("rally_point",[0,0]))
        rows.append("\t".join(map(str,[action["tick"], ",".join(map(str,ids)), order, x, y,
                     action.get("waypoint_target_id",-1), action.get("build_type",action["action_id"]),
                     int(action["stop"]),int(action["queued"]),int(action["keep_build_queue"])])))
    print(f"{len(rows)-len(actors)-1} commands, {len(unbound)} unmapped actors")
    return "\n".join(rows)+"\n"


def prepare(replay,side):
    folder=arena.RUNS/"human"/("practice-"+replay.stem)
    (folder/"replays").mkdir(parents=True,exist_ok=True)
    dest=folder/"replays"/replay.name
    if dest.exists() and dest.read_bytes()!=replay.read_bytes():
        raise ValueError("A different replay already exists in this practice folder")
    if not dest.exists():
        shutil.copy2(replay,dest)
    arena.write(folder/"issued-commands.json",replay_orders.inspect(dest))
    env=os.environ.copy()
    env["JAVA_TOOL_OPTIONS"]=env.get("JAVA_TOOL_OPTIONS","")+" -Drwai.auditBuildings=true"
    subprocess.run([sys.executable,"-X","utf8","-c",
                    "from pathlib import Path; import sys,play_local; "
                    "sys.exit(play_local.verify(Path(sys.argv[1]),sys.argv[2]))",
                    str(folder),dest.name],check=True,env=env,cwd=arena.ROOT)
    output=folder/"drill.tsv"
    output.write_text(make_fixture(folder,side),encoding="utf8",newline="\n")
    print(output)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("replay",type=Path)
    parser.add_argument("--side",type=int,default=0)
    args=parser.parse_args()
    prepare(args.replay,args.side)
