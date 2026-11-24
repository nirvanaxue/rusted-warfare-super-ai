"""Replay artillery fire, cannon damage, visibility, and nearby ground support."""

import argparse
from bisect import bisect_left
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from math import hypot
import shutil

import arena


ARTILLERY = {"c_artillery", "artillery", "heavyArtillery", "mechArtillery"}
BREACH_TICKS = 3600
ESCORT_MINIMUM = 2


def summarize(tape, side):
    cannon_states = defaultdict(list)
    opportunities = Counter()
    latest_aim = {}
    aim_switches = 0
    for frame in tape["frames"]:
        tick = frame["tick"]
        own = frame["sides"][side]
        guns = {gun["id"]: gun for gun in own["guns"]}
        for cannon in own["cannons"]:
            cannon_states[cannon["id"]].append((tick, cannon, guns))
        for gun in guns.values():
            available = [site for site in own["cannons"] if gun["id"] in site["in_range"]]
            if not available:
                continue
            targets = {site["id"] for site in available if site["visible"]}
            opportunities["gun_samples_in_cannon_range"] += 1
            if targets:
                opportunities["gun_samples_with_visible_cannon_in_range"] += 1
                if gun.get("aim") in targets:
                    opportunities["gun_samples_aiming_at_visible_cannon_in_range"] += 1
                elif gun.get("aim") is None:
                    opportunities["gun_samples_no_active_aim_with_visible_cannon_in_range"] += 1
                else:
                    opportunities["gun_samples_other_aim_with_visible_cannon_in_range"] += 1
            if gun["escorts"] >= ESCORT_MINIMUM:
                opportunities["gun_samples_in_range_with_escorts"] += 1
            aim = gun.get("aim")
            if aim is not None and gun["id"] in latest_aim and latest_aim[gun["id"]] != aim:
                aim_switches += 1
            if aim is not None:
                latest_aim[gun["id"]] = aim

    shots = [shot for shot in tape["shots"] if shot["side"] == side]
    artillery_hits = defaultdict(list)
    all_cannon_hits = defaultdict(list)
    for hit in tape["hits"]:
        if hit["unit_side"] == 1 - side and hit["unit"] in cannon_states:
            all_cannon_hits[hit["unit"]].append(hit)
            if hit.get("attacker_side") == side and hit.get("attacker_type") in ARTILLERY and hit["hp_lost"] > 0:
                artillery_hits[hit["unit"]].append(hit)
    cannon_deaths = {loss["unit"]: loss["tick"] for loss in tape["losses"] if loss["unit_side"] == 1 - side}
    towers = [summarize_cannon(ident, frames, artillery_hits[ident], all_cannon_hits[ident], cannon_deaths.get(ident))
              for ident, frames in cannon_states.items()]
    hit_towers = [cannon for cannon in towers if cannon["artillery_hits"]]
    first = min(hit_towers, key=lambda cannon: cannon["first_artillery_hit_tick"], default=None)
    sustained = [cannon for cannon in hit_towers if cannon["sustained_breach"]]
    replacement = sum(any(0 < new["first_complete_tick"] - old["death_tick"] <= 5400
                          and hypot(new["x"] - old["x"], new["y"] - old["y"]) <= 190
                          for new in towers) for old in hit_towers if old["death_tick"] is not None)
    first_breach = min((cannon["death_tick"] for cannon in sustained), default=None)
    losses = artillery_loss_context(tape, side)
    return {**opportunities, "aim_switches_during_cannon_range": aim_switches,
            "artillery_shots": len(shots), "shots_with_known_aim": sum("aim" in shot for shot in shots),
            "shots_aimed_at_cannons": sum(shot.get("aim") in cannon_states for shot in shots),
            "artillery_hits_on_cannons": sum(cannon["artillery_hits"] for cannon in towers),
            "artillery_hp_damage_on_cannons": round(sum(cannon["artillery_hp_damage"] for cannon in towers), 2),
            "artillery_losses": losses["total"], "artillery_loss_context": losses,
            "cannons_hit_by_artillery": len(hit_towers),
            "cannons_killed_after_artillery_hit": sum(cannon["death_tick"] is not None for cannon in hit_towers),
            "artillery_damaged_cannons_with_nearby_new_cannon_within_90s": replacement,
            "sustained_breaches": len(sustained), "first_hit_cannon": first["id"] if first else None,
            "first_sustained_breach_tick": first_breach,
            "first_hit_cannon_cleared_within_60s": bool(first and first["death_tick"] is not None
                    and first["death_tick"] - first["first_artillery_hit_tick"] <= BREACH_TICKS),
            "first_hit_cannon_breached": bool(first and first["sustained_breach"]), "cannons": towers}


def artillery_loss_context(tape, side):
    frames = tape["frames"]
    ticks = [frame["tick"] for frame in frames]
    deaths = [loss for loss in tape["losses"] if loss["unit_side"] == side and loss["unit_type"] in ARTILLERY]
    previous = []
    for loss in deaths:
        index = bisect_left(ticks, loss["tick"]) - 1
        if index < 0 or loss["tick"] - ticks[index] > tape["sample_ticks"]:
            continue
        gun = next((gun for gun in frames[index]["sides"][side]["guns"] if gun["id"] == loss["unit"]), None)
        if gun is not None:
            previous.append(gun)
    return {"total": len(deaths), "attacker_types": dict(Counter(row.get("attacker_type", "unattributed") for row in deaths)),
            "sampled_immediately_before": len(previous),
            "fewer_than_two_healthy_escorts": sum(gun["escorts"] < ESCORT_MINIMUM for gun in previous),
            "previous_orders": dict(Counter(gun.get("order", "idle") for gun in previous))}


def summarize_cannon(ident, frames, hits, all_hits, death):
    ranged = [(tick, site, guns) for tick, site, guns in frames if site["in_range"]]
    first_in_range = ranged[0][0] if ranged else None
    supported = [tick for tick, site, guns in ranged if any(guns[gun]["escorts"] >= ESCORT_MINIMUM
                                                         for gun in site["in_range"])]
    sight_cuts = sum(previous[1]["visible"] and not site["visible"] and bool(site["in_range"])
                     for previous, (tick, site, guns) in zip(frames, frames[1:]) if tick - previous[0] == 60)
    simultaneous = [sum(guns[gun].get("aim") == ident for gun in site["in_range"])
                    for _, site, guns in ranged if site["visible"]]
    recovered = 0.0
    hit_index = 0
    for (start, earlier, _), (stop, later, _) in zip(frames, frames[1:]):
        damage = 0.0
        while hit_index < len(all_hits) and all_hits[hit_index]["tick"] <= stop:
            hit = all_hits[hit_index]
            if hit["tick"] > start:
                damage += hit["hp_lost"]
            hit_index += 1
        if earlier["type"] == later["type"] and earlier["max_hp"] == later["max_hp"]:
            restored = later["hp"] - earlier["hp"] + damage
            if restored >= 1:
                recovered += restored
    first_hit = hits[0]["tick"] if hits else None
    breach = False
    if death is not None:
        # Include the lethal hit, then count actual hits on this cannon within the preceding minute.
        breach = sum(death - BREACH_TICKS <= hit["tick"] <= death for hit in hits) >= 3
    return {"id": ident, "type": frames[0][1]["type"], "x": frames[0][1]["x"], "y": frames[0][1]["y"],
            "first_complete_tick": frames[0][0],
            "first_in_range_tick": first_in_range, "first_escorted_in_range_tick": supported[0] if supported else None,
            "in_range_samples": len(ranged), "in_range_but_hidden_samples": sum(not s["visible"] for _, s, _ in ranged),
            "visibility_cuts_with_guns_in_range": sight_cuts, "max_simultaneous_gun_aims": max(simultaneous, default=0),
            "artillery_hits": len(hits), "artillery_hp_damage": round(sum(hit["hp_lost"] for hit in hits), 2),
            "recovered_hp_observed": round(recovered, 2), "repair_order_samples": sum(s["repair_orders"] > 0 for _, s, _ in frames),
            "first_artillery_hit_tick": first_hit, "last_artillery_hit_tick": hits[-1]["tick"] if hits else None,
            "death_tick": death, "sustained_breach": breach}


def audit_case(root, output, plan, index):
    source = arena.job(root, index)
    item = plan["jobs"][index]
    result = arena.read(source / "result.json")
    if result["status"] != "valid" or (result["map"], result["seed"]) != (item["match"]["map"], item["match"]["seed"]):
        raise ValueError(f"The result differs from the fixture at {source}")
    directory = arena.job(output, index)
    replay = directory / result["replay"]
    replay.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source / result["replay"], replay)
    verified = arena.verify_replay(directory, result, audit_siege=True)
    row = {"match": index, "policy": item["candidate"], "side": item["side"], "map": result["map"], "seed": result["seed"],
           "verified": verified, "tape": (directory / "replay-siege.json").relative_to(arena.ROOT).as_posix()}
    if verified:
        tape = arena.read(directory / "replay-siege.json")
        row.update(summarize(tape, item["side"]))
    return row


def audit(root, indices, workers):
    plan = arena.read(root / "plan.json")
    output = arena.RUNS / ("siege-trace-" + root.name)
    with ThreadPoolExecutor(max_workers=workers) as pool:
        cases = list(pool.map(lambda index: audit_case(root, output, plan, index), indices))
    result = {"run": root.name, "original_engine_fingerprint": plan["fingerprint"],
              "audit_engine_fingerprint": arena.engine_fingerprint(), "breach_window_ticks": BREACH_TICKS,
              "breach_minimum_artillery_hits": 3, "escort_minimum": ESCORT_MINIMUM,
              "verified": sum(case["verified"] for case in cases), "matches": cases}
    arena.write(output / "siege-summary.json", result)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", required=True)
    parser.add_argument("--match", type=int, action="append")
    parser.add_argument("--workers", type=int, choices=range(1, 9), default=4)
    args = parser.parse_args()
    if not args.run or any(not (c.isascii() and (c.isalnum() or c in "-_")) for c in args.run):
        parser.error("Use an ASCII run name")
    root = arena.RUNS / args.run
    jobs = arena.read(root / "plan.json")["jobs"]
    indices = list(dict.fromkeys(args.match)) if args.match else list(range(len(jobs)))
    if any(index < 0 or index >= len(jobs) for index in indices):
        parser.error("Match index is outside the pinned plan")
    result = audit(root, indices, args.workers)
    print(f'{args.run}: {result["verified"]}/{len(indices)} native siege replays verified')
    return int(result["verified"] != len(indices))


if __name__ == "__main__":
    raise SystemExit(main())
