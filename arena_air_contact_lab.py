"""Mirrored air-escort mechanism fixture. Measurements are never victories."""
import argparse
from datetime import datetime
import re
import time
import arena


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run",required=True)
    p.add_argument("--deadline",required=True)
    opt=p.parse_args()
    try:
        date=datetime.fromisoformat(opt.deadline.replace("Z","+00:00"))
        if date.utcoffset() is None:
            raise ValueError()
    except ValueError:
        p.error("timezone-qualified deadline needed")
    if not re.fullmatch(r"[a-zA-Z0-9_-]+",opt.run) or date.timestamp()<=time.time():
        p.error("invalid name or expired deadline")
    outcomes=[]
    with arena.coordinator_lock(arena.ROOT/".local"):
        out=arena.RUNS/opt.run
        out.mkdir(parents=True,exist_ok=False)
        m=arena.read(arena.ROOT/"training.json")["development"][0]
        for seed in (1741,1753):
            for side in (0,1):
                left,right=("arena-escort-drill","arena-intercept-drill")
                if side:
                    left,right=right,left
                spec=arena.spec(m,left,right,seed,90)
                spec["role_fixture"]="air-escort-contact"
                base={"seed":seed,"escort_side":side,"spec":spec}
                budget=min(55,date.timestamp()-time.time())
                if budget>=3:
                    spec["wall_seconds"]=budget
                    directory=out/f"pair-{seed}-side-{side}"
                    native=arena.run_match(spec,directory)
                    if native["status"]=="valid" and arena.verify_replay(directory,native,audit_air_outcome=True):
                        base["evidence"]=arena.read(directory/"replay-air-outcome.json")
                    else:
                        base["error"]="fixture not verified"
                    base["simulated_ticks"]=native.get("ticks")
                else:
                    base["error"]="project cutoff"
                outcomes.append(base)
                arena.write(out/"air-contact.json",
                            {"mode":"noncompetitive_mechanism_fixture","engine":arena.engine_fingerprint(),"rows":outcomes})
    return int(any("error" in x for x in outcomes))


if __name__=="__main__":
    raise SystemExit(main())
