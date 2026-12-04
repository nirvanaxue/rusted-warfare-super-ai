"""Native cargo fixture on two stock island maps, never competitive observations."""
import argparse
from datetime import datetime
from hashlib import file_digest
import re
import time
import arena


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--deadline",required=True)
    p.add_argument("--full-cycle",action="store_true")
    opt=p.parse_args()
    try:
        end=datetime.fromisoformat(opt.deadline.replace("Z","+00:00"))
        if end.utcoffset() is None or end.timestamp()<=time.time()+3:
            raise ValueError
    except ValueError:
        p.error("a future, timezone-qualified deadline is required")
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",opt.run):
        p.error("invalid run name")
    with arena.coordinator_lock(arena.ROOT/".local"):
        out=arena.RUNS/opt.run
        out.mkdir(parents=True,exist_ok=False)
        configs=arena.read(arena.ROOT/"training-island-bridge-cash.json")
        engine=arena.engine_fingerprint()
        attestation=arena.read(arena.ROOT/".local"/"engine-build-source.json")
        if attestation.get("engine")!=engine:
            raise ValueError("diagnostic engine identity differs from the actual build stamp")
        cases=[]
        for i,map_name in enumerate(configs["development"]):
            for side in (0,1):
                budget=min(60,(end.timestamp()-time.time())/2)
                policy="arena-allocator-drill"
                spec=arena.spec(map_name,policy,policy,2551,150 if opt.full_cycle else 90,budget)
                spec["role_fixture"]=f"ferry-{'mine' if opt.full_cycle else 'crossing'}-{side}"
                d=out/f"map-{i}-seat-{side}"
                result=arena.run_match(spec,d) if budget>=3 else {"status":"not_started"}
                witness=result.get("ferry_fixture")
                replay=False
                if result.get("status")=="valid":
                    if end.timestamp()-time.time()>10:
                        replay=arena.verify_replay(d,result)
                    with (d/result["replay"]).open("rb") as raw:
                        result["replay_sha256"]=file_digest(raw,"sha256").hexdigest()
                engine_log=d/"engine.log"
                if not witness and engine_log.is_file():
                    result["end_of_engine_log"]=engine_log.read_text(errors="replace").splitlines()[-12:]
                cases.append({"map":map_name,"side":side,"fixture":witness,"observational_replay_verified":replay,
                              "spec":spec,"engine_result":result})
                arena.write(out/"ferry.json",{"kind":"not_competitive","engine":engine,
                                             "build":attestation,"cases":cases})
    key="full_cycle_observed" if opt.full_cycle else "crossing_observed"
    return int(not all(x["fixture"] and x["fixture"].get(key)
                       and x["observational_replay_verified"] for x in cases))


if __name__=="__main__":
    raise SystemExit(main())
