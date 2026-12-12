"""Derive a local, auditable player playbook from a completed RWX duel only."""
from collections import Counter
import hashlib
import math
from pathlib import Path
import subprocess

import arena
from replay_orders import inspect as orders


def sight(review_dir, replay):
    command = [*arena.launch_arguments(review_dir), "--audit-mine-sight",
               Path(replay["replay"]).name, str(replay["ticks"])]
    log = review_dir / "replay-mine-sight.log"
    with log.open("wb") as stream:
        result = subprocess.run(command, cwd=review_dir, stdout=stream, stderr=subprocess.STDOUT, timeout=180)
    output = log.read_text(encoding="utf-8", errors="replace")
    if (result.returncode or "RWAI_REPLAY_OK" not in output or "end of replay block found" not in output
            or "checksums don't match" in output or "This replay might be out of sync" in output):
        raise ValueError("Mine sight replay failed verification")
    return arena.read(review_dir / "replay-mine-sight.json")


def summarize(info, replay, command_data, trace, vision, siege, result):
    side, rival = info["human_side"], info["ai_side"]
    secs = replay["game_millis"] / 1000 / replay["ticks"]
    by_side = [[row for row in command_data["commands"] if row["team"] == s] for s in (side, rival)]
    player, ai = by_side
    def fmt(tick):
        if tick is None or tick < 0:
            return "未观察到"
        seconds = int(tick * secs)
        return f"{seconds//60}:{seconds%60:02d}"

    def first(rows, condition):
        return next((r["tick"] for r in rows if condition(r)), None)

    def mines(team):
        return sum(m["build_progress"] >= 1 for m in team["resource_sites"])

    def first_combat(s):
        for frame in trace:
            units = frame["teams"][s]["army_trace"]
            if units:
                return {"tick":frame["tick"], "type":units[0]["type"]}
        return None

    def milestone(rows):
        return {
            "建矿":first(rows, lambda r:r.get("build_type","").startswith("extractor")),
            "补工兵":first(rows, lambda r:r.get("action_id")=="u_builder"),
            "协建或维修":first(rows, lambda r:r.get("order")=="repair"),
            "升级采集器":first(rows, lambda r:r.get("action_id","").startswith("extractorT2")),
            "陆军工厂":first(rows, lambda r:r.get("build_type")=="landFactory"),
            "机甲工厂":first(rows, lambda r:r.get("build_type")=="mechFactory"),
            "空军工厂":first(rows, lambda r:r.get("build_type")=="airFactory"),
            "机甲工厂升级":first(rows, lambda r:r.get("action_id","").startswith("mechFactoryT2")),
            "防空塔或防空机甲":first(rows,lambda r:"antiair" in r.get("build_type","").lower()
                                 or r.get("action_id")=="u_mechMissile"),
            "机枪机甲":first(rows, lambda r:r.get("action_id")=="u_mechMinigun"),
            "激光机甲":first(rows, lambda r:r.get("action_id")=="u_mechLaser"),
        }
    pm, am = [milestone(rows) for rows in by_side]
    timeline = []
    for frame in trace:
        pair = [frame["teams"][s] for s in (side,rival)]
        timeline.append({"tick":frame["tick"],"mines":[mines(t) for t in pair],
                         "credits":[round(t["credits"]) for t in pair],
                         "combatants":[len(t["army_trace"]) for t in pair],
                         "contact":[t["visible_enemy_units"] for t in pair]})
    ai_sight = next(v["sites"] for v in vision["observers"] if v["side"] == rival)
    actual = [s for s in ai_sight if s["first_enemy_extractor_tick"] >= 0]
    blind = [s for s in actual if s["first_seen_enemy_extractor_tick"] < 0]
    observing = [s for s in actual if s["first_seen_enemy_extractor_tick"] >= 0]
    late = [s for s in observing if (s["first_seen_enemy_extractor_tick"] - s["first_enemy_extractor_tick"]) * secs > 45]
    captures = sorted([s for s in actual if s["first_enemy_extractor_ready_tick"] >= 0],
                      key=lambda s:s["first_enemy_extractor_ready_tick"])
    first_attacks = {}
    for hit in siege["hits"]:
        if hit.get("attacker_side") not in (side, rival) or hit["unit_side"] == hit["attacker_side"]:
            continue
        first_attacks.setdefault(hit["attacker_side"],hit)
    lost = [h for h in siege["losses"] if h.get("attacker_side")==side and h["unit_side"]==rival]
    destroyed = [h for h in lost if h["unit_type"].startswith("extractor")]
    recaptured = []
    for h in destroyed:
        at = next((f["tick"] for f in trace if f["tick"] > h["tick"] and any(
            math.hypot(u["x"]-h["unit_x"],u["y"]-h["unit_y"]) < 35 and u["build_progress"] >= 1
            for u in f["teams"][side]["resource_sites"])),None)
        if at is not None:
            recaptured.append({"loss_tick":h["tick"],"occupied_tick":at,"x":h["unit_x"],"y":h["unit_y"]})
    first_unit = [first_combat(s) for s in (side,rival)]
    starts = [r for r in player if r["tick"] * secs <= 180 and (
        r.get("build_type") or r.get("order")=="repair" or r.get("action_id","-1")!="-1")]
    ideas = []
    if blind or late:
        ideas.append(f"玩家施工过的矿点中有 {len(blind)} 个全局未被 AI 发现，{len(late)} 个开工超过 45 秒才被发现。"
                     "下一轮对比固定巡查与按失去视野时长派侦察，统计发现延迟和两分钟后仍在生产的矿数。")
    if len(captures)>=2:
        ideas.append(f"玩家在 {fmt(captures[1]['first_enemy_extractor_ready_tick'])} 前后已有第二处矿位完工。"
                     "把这个时间作为扩张对照，测试第二名工兵独立抢矿与留家协建对首批主力完工的影响。")
    if recaptured:
        gap = min((s["occupied_tick"]-s["loss_tick"])*secs for s in recaptured)
        ideas.append(f"玩家在 AI 掉矿后接管过 {len(recaptured)} 次矿位，最快约 {gap:.0f} 秒在采样中见到完工。"
                     "测试主力拆矿后就近留守一队并派工兵跟进，核对接管收益和正面兵力损失。")
    if lost:
        attacker = Counter(h.get("attacker_type","未知") for h in lost).most_common(1)[0]
        ideas.append(f"记录范围内，玩家的 {attacker[0]} 完成 {attacker[1]} 次最后一击。"
                     "复查它首次进入己方视野时附近的守军与工兵，再测试提前回防是否保住首个受袭目标。")
    if pm["防空塔或防空机甲"] is not None and pm["防空塔或防空机甲"]*secs <= 180:
        ideas.append("前三分钟已出现玩家防空指令。以相同开局模拟抢矿时提前防空，比较改道和继续进攻的飞机损失。")
    if not ideas:
        ideas.append("目前没有足够的交战或扩张证据。保留开局指令，等待更多对局后再做规则调整。")
    outcome = {"defeat":"AI 获胜","victory":"玩家获胜"}.get(result.get("outcome"),"未读到正式结算")
    summary = {"run":info["run"],"policy":info["policy"],"map":info["map"],"rules":info["rules"],
               "human_side":side,"result":result,"replay":replay,"human_orders":len(player),"ai_orders":len(ai),
               "player_milestones":pm,"ai_milestones":am,"player_first_three_minutes":starts,
               "player_builds":dict(Counter(r["build_type"] for r in player if "build_type" in r)),
               "player_mines_from_ai_sight":actual,"first_combat_samples":first_unit,"opening_hits":first_attacks,
               "player_last_hits_in_audit":lost,"occupied_after_loss":recaptured,
               "timeline_player_then_ai":timeline,"test_hypotheses":ideas}
    lines = ["# 真人对局复盘", "", f"{info['run']}　|　{outcome}　|　游戏时长 {fmt(replay['ticks'])}",
             "",f"录像通过引擎校验。玩家发出 {len(player)} 条指令，AI 发出 {len(ai)} 条指令。以下时间按本局原生时钟换算。", "",
             "## 开局指令", "", "表内记录首次下令的时间。是否完工另见录像采样。", "",
             "| 操作 | 玩家 | AI |", "|---|---|---|"]
    lines.extend(f"| {key} | {fmt(pm[key])} | {fmt(am[key])} |" for key in pm if pm[key] is not None or am[key] is not None)
    lines += ["", "## 矿位与视野", "", f"玩家在 {len(actual)} 处矿点开工。AI 在视线内发现过其中 {len(observing)} 处。逐帧检查缺失 {vision['missing_ticks']} 帧。",
              "", "| 世界坐标 | 首次开工 | 首次完工 | AI 首次看见采集器 |","|---|---|---|---|"]
    for site in sorted(actual,key=lambda s:s["first_enemy_extractor_tick"]):
        lines.append(f"| ({site['x']:.0f}, {site['y']:.0f}) | {fmt(site['first_enemy_extractor_tick'])} | {fmt(site['first_enemy_extractor_ready_tick'])} | {fmt(site['first_seen_enemy_extractor_tick'])} |")
    lines += ["","## 局势变化","","数据约每 9.6 秒采样，表中每六个采样点列一次。每栏左侧为玩家，右侧为 AI。","",
              "| 时刻 | 完工矿数 | 作战单位 | 余额 |","|---|---|---|---|"]
    for i,r in enumerate(timeline):
        if i%6 and i!=len(timeline)-1:
            continue
        values = [f"{r[field][0]} / {r[field][1]}" for field in ("mines","combatants","credits")]
        lines.append(f"| {fmt(r['tick'])} | " + " | ".join(values) + " |")
    lines += ["","## 值得复查的操作","","伤害记录覆盖总部、采集器、陆厂、部分炮塔和炮兵。其余单位以原生录像和位置采样为准。"]
    for s,label in ((side,'玩家'),(rival,'AI')):
        if s in first_attacks:
            hit=first_attacks[s]
            lines.append(f"- {fmt(hit['tick'])} 首次记录到{label}的 {hit.get('attacker_type','单位')} 命中 {hit['unit_type']}。")
    for e in lost[:12]:
        lines.append(f"- {fmt(e['tick'])} 玩家的 {e.get('attacker_type','单位')} 摧毁 AI 的 {e['unit_type']}，位置 ({e['unit_x']:.0f}, {e['unit_y']:.0f})。")
    lines += ["","## 下一轮对照","","下列假设只来自这一局。实际策略保持原样，下一轮按同图、同收入、同迷雾、双方换边验证。",""]
    lines.extend(f"- {idea}" for idea in ideas)
    return summary, "\n".join(lines) + "\n"


def review(directory, result):
    info = arena.read(directory/"play.json")
    dest = directory/"review"
    replay = arena.read(dest/"replay.json")
    if not replay["native_verified"]:
        raise ValueError("Expected verified replay")
    recording = dest/replay["replay"]
    command_data = orders(recording)
    arena.write(dest/"issued-commands.json", command_data)
    vision = sight(dest, replay)
    if not arena.verify_replay(dest, replay, audit_siege=True):
        raise RuntimeError("Native damage audit failed")
    summary, report = summarize(info, replay, command_data, arena.read(dest/"replay-trace.json"),
                                vision, arena.read(dest/"replay-siege.json"), result)
    summary["sha256"] = hashlib.sha256(recording.read_bytes()).hexdigest()
    arena.write(dest/"duel-summary.json", summary)
    (dest/"duel-review.md").write_text(report,encoding="utf-8")
    # The trial uses separate JVMs and only runs after the replay has been finalized and verified.
    from duel_probe import probe
    try:
        conclusion = probe(dest/"scout-trial", summary, arena.read(dest/"replay-trace.json"))
    except Exception as exc:
        import traceback
        (dest/"trial-error.log").write_text(traceback.format_exc(), encoding="utf-8")
        conclusion = f"对照未完成，已保留原始录像和复盘。{exc}"
    report += "\n## 首批空军数量测试\n\n" + conclusion + "\n"
    (dest/"duel-review.md").write_text(report,encoding="utf-8")
    return summary
