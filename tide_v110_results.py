"""Audit the 0.1.10 paired challenge. Keep recordings, logs and drill inputs outside this report."""
import argparse
import collections
import hashlib
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parent
SRC=ROOT/'overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training'
DEV={23,11,20,0,26,15,3,19,31,4,9,22,1,2,5,6,7,8,10,12,13,14,16,17,18,24,25,28,37,38,40,42,45,47}


def summary(rows):
    c=collections.Counter(row["outcome"] for row in rows)
    return dict(games=len(rows),win=c["win"],loss=c["loss"],timeout=c["timeout"],draw=c["draw"],
                verified=sum(row["replay_ok"] for row in rows))


def load_group(name,maps):
    d=ROOT/"runs"/("tide-v110-"+name)
    plan=json.loads((d/"plan.json").read_bytes())
    report=json.loads((d/"report.json").read_bytes())
    assert len(plan["jobs"])==len(report["rows"])
    assert maps==plan["maps"] and plan["fingerprint"]==report["fingerprint"]
    assert plan["config"]["lab"]
    for f in SRC.glob("*.java"):
        if f.name!="TrainingStrategy.java":
            assert f.read_bytes()==(d/"sources"/f.name).read_bytes(), f.name
    rows=[]
    keys=set()
    for i,row in enumerate(report["rows"]):
        spec=plan["jobs"][i]
        assert i==row["index"] and all(spec[k]==row[k] for k in ["side","policy","opponent","map"])
        s=row["side"]
        key=(row["map"],s,row["policy"],row["opponent"])
        assert key not in keys
        keys.add(key)
        job=d/f"match-{i:04d}"
        result=json.loads((job/"result.json").read_bytes())
        assert result["status"]=="valid" and result["start_credits"]==[4000,4000]
        assert result["fog"]=="line-of-sight" and result["peace_seconds"]==0 and result["income"]==2.5
        assert result["seed"]==row["seed"] and result["map"]=="maps/skirmish/"+maps[row["map"]]
        expected=[1,1]
        if row["policy"]=="plus":
            expected[s]=1.5
        assert result["team_income_factors"]==expected
        assert row["outcome"]==("loss" if result["outcome"]=="win" and result["winner"]!=s else result["outcome"])
        assert row["outcome"] in ("win","loss","timeout","draw")
        assert (job/result["replay"]).stat().st_size>0
        info={k:row[k] for k in ("index","map","policy","opponent","side","island","outcome","seconds","replay_ok")}
        if (job/"replay-trace.json").is_file():
            tr=json.loads((job/"replay-trace.json").read_bytes())
            info["first_yard_sample"]=next((int(q["tick"]/60) for q in tr
                                             if q["teams"][s]["units"].get("seaFactory")),None)
            info["first_ship_sample"]=next((int(q["tick"]/60) for q in tr
                                             if q["teams"][s]["army_by_movement"].get("WATER")),None)
        rows.append(info)
    assert all((m,1-s,c,o) in keys for m,s,c,o in keys)
    if name=="full":
        assert keys=={(m,s,"new","ref19") for m in range(49) for s in [0,1]}
    return dict(run=name,seed=plan["config"]["seeds"],limit=plan["config"]["seconds"],
                fingerprint=plan["fingerprint"],summary=summary(rows),rows=rows)


def audit(apk,groups):
    maps=json.loads((ROOT/"reports/tide-v019.json").read_bytes())["maps"]
    with apk.open("rb") as f:
        digest=hashlib.file_digest(f,"sha256").hexdigest()
    data=dict(version="0.1.10",maps=maps,android_sha256=digest,development=sorted(DEV),
              credits=4000,income=2.5,fog="line-of-sight",groups={})
    for k in groups:
        g=load_group(k,maps)
        data["groups"][k]=g
        print(k,g["summary"])
        if k=="full":
            g["other_maps"]=summary([r for r in g["rows"] if r["map"] not in DEV])
            g["per_side"]=[summary([r for r in g["rows"] if r["side"]==s]) for s in (0,1)]
            print("other_maps",g["other_maps"],"per_side",g["per_side"])
    return data


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("apk",type=Path)
    parser.add_argument("--groups",default="full,shore,nuclear")
    parser.add_argument("--save",type=Path)
    args=parser.parse_args()
    data=audit(args.apk,args.groups.split(","))
    if args.save:
        args.save.write_text(json.dumps(data,ensure_ascii=False,indent=2)+"\n",encoding="utf8",newline="\n")
