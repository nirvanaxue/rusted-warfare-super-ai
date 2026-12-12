"""Generate one opening variant from a verified duel and test it outside the live JVM."""
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import hashlib
import math
import os
from pathlib import Path
import subprocess
from unittest.mock import patch

import arena
import play_local

# These are visible classes in the completed replay, not live enemy reads.
AIR_DEFENCE = {
    "mechMissile", "mechHeavyMissile", "mechLaser", "c_interceptor", "heavyInterceptor",
    "c_helicopter", "missileAirship", "hoverTank", "heavyTank", "c_heavyTank", "c_hoverTank",
}


def fit(summary, trace):
    replay = summary["replay"]
    if (not replay["native_verified"] or summary["human_orders"] < 3
            or replay["game_millis"] < 120000 or summary["rules"]["income"] < 1.7):
        return None
    player = summary["human_side"]
    contact = next(((frame["tick"], unit) for frame in trace
                    for unit,n in frame["teams"][player]["units"].items()
                    if n and (unit in AIR_DEFENCE or "antiair" in unit.lower())),None)
    # A first sighting is an upper bound on completion. Budget one sample of uncertainty.
    seconds_per_tick = replay["game_millis"] / (1000 * replay["ticks"])
    first = round(contact[0]*seconds_per_tick, 1) if contact else None
    # Estimate one arrival at ~50 s, then one every ~5.6 s. Use a small discrete range.
    limit = min(8, max(2, 1 + math.floor(((first if first is not None else 120)
                                        - 600*seconds_per_tick - 50) / 5.6)))
    builds = [r["build_type"] for r in summary["player_first_three_minutes"]
              if r.get("build_type") in ("airFactory","landFactory","mechFactory")]
    proxy = {"airFactory":"air-raid", "mechFactory":"land-mech-room:6:5:500:900",
             "landFactory":"rush"}.get(next(iter(builds),None),"boom")
    return {"first_sampled_aa_s":first, "first_sampled_aa":contact[1] if contact else None,
            "first_factory_order":next(iter(builds),None), "limit":limit, "default":6,
            "opponents":[proxy, "air-raid" if proxy!="air-raid" else "land-mech-room:6:5:500:900"]}


def probe(folder, summary, trace):
    model = fit(summary, trace)
    if model is None:
        return "本局的时长、玩家指令数或收入条件不足以检验快速空军开局，保留录像和复盘。"
    evidence = {"source_sha256":summary["sha256"], "model":model, "promoted":False}
    folder.mkdir(exist_ok=True)
    arena.write(folder/"model.json", evidence)
    if model["limit"] == 6:
        return "按本局采样估计，首批轻型飞机上限仍为 6 架，没有产生新参数，未重复跑相同策略。"
    sdk, libs = arena.paths()
    config = arena.read(arena.ROOT/"reports"/"crimson-20261212.json")
    fingerprint = arena.engine_fingerprint()
    key = next(p for p in config["sources"] if p.endswith("/CrimsonEconomy.java"))
    source = (arena.ROOT/key).read_bytes()
    if hashlib.sha256(source).hexdigest() != config["sources"][key]:
        raise ValueError("Live economy source changed")
    code = source.decode("utf-8")
    if code.count("earlyAircraft < 6 &&") != 1:
        raise ValueError("Unsupported opening version")
    # Identical binaries for both arms. Only this isolated classpath sees the alternative cap.
    code = code.replace("earlyAircraft < 6 &&", 'earlyAircraft < Integer.getInteger("trial.scouts", 6) &&')
    classes = folder/"classes"
    classes.mkdir(exist_ok=True)
    trial = folder/"CrimsonEconomy.java"
    trial.write_text(code,encoding="utf-8")
    with (folder/"build.log").open("wb") as log:
        subprocess.run([sdk.with_name("javac.exe"),"-proc:none","-encoding","UTF-8","-cp",str(libs/"*"),
                        "-d",classes,trial],stdout=log,stderr=subprocess.STDOUT,timeout=90,check=True)
    jobs = []
    for opponent in model["opponents"]:
        for side in [0,1]:
            for cap in (6,model["limit"]):
                policies = [play_local.CRIMSON,opponent]
                if side:
                    policies.reverse()
                match = arena.spec(summary["map"],*policies,28979,1200,wall_seconds=150,
                                   income=summary["rules"]["income"])
                jobs.append({"cap":cap,"side":side,"opponent":opponent,"match":match})
    evidence.update(jobs=jobs, base_engine=fingerprint,
                    trial_source_sha256=hashlib.sha256(trial.read_bytes()).hexdigest())
    arena.write(folder/"plan.json",evidence)
    native=arena.launch_arguments

    def launch(directory,*,income=1):
        arguments=native(directory,income=income)
        idx=arguments.index("-cp")
        arguments[idx+1]=str(classes)+os.pathsep+arguments[idx+1]
        cap=jobs[int(directory.name.split("-")[-1])]["cap"]
        arguments.insert(idx,f"-Dtrial.scouts={cap}")
        return arguments

    def play(index):
        item=jobs[index]
        d=arena.job(folder,index)
        result=arena.run_match(item["match"],d)
        if result["status"]!="valid":
            raise RuntimeError(f"Invalid match {index}")
        log=(d/"engine.log").read_text(encoding="utf-8",errors="replace")
        side=item["side"]
        if f"RWAI_CRIMSON team={side}" not in log or result["start_credits"]!=[4000,4000]:
            raise ValueError("Unexpected build or lobby")
        ok=arena.verify_replay(d,result)
        outcome=result["outcome"]
        if outcome=="win" and side!=result["winner"]:
            outcome="loss"
        sent=sum(f"CRIMSON_TRAIN team={side} " in line and "type=lightGunship " in line for line in log.splitlines())
        return {"index":index,"outcome":outcome,"ordered":sent,"verified":ok,"ticks":result["ticks"]}

    with patch.object(arena,"launch_arguments",launch), ThreadPoolExecutor(max_workers=2) as pool:
        rows=list(pool.map(play,range(len(jobs))))
    evidence["results"]=rows
    evidence["different_orders"]=sum(a["ordered"]!=b["ordered"] for a,b in zip(rows[::2],rows[1::2]))
    arena.write(folder/"results.json",evidence)
    if not all(row["verified"] for row in rows):
        return "对照局有原生录像校验未通过，仅保留诊断数据。"
    def totals(group):
        c=Counter(row["outcome"] for row in group)
        return f'{c["win"]} 胜、{c["loss"]} 负、{c["timeout"]} 超时、{c["draw"]} 平'
    when = (f'{model["first_sampled_aa_s"]} 秒首次在采样中看到玩家的 {model["first_sampled_aa"]}'
            if model["first_sampled_aa"] else "没有在采样中发现所列的防空单位")
    return (f'{when}。根据这个时间试算首批轻型飞机上限，原版 6 架，候选 {model["limit"]} 架。'
            f'同图同收入对两个脚本换边重测，原版 {totals(rows[::2])}，候选 {totals(rows[1::2])}。'
            f'4 对中有 {evidence["different_orders"]} 对的实际生产指令数发生变化。'
            '这只是近似对手的小样本对照，尚未更改真人对战策略。')
