"""Read issued commands in a finalized RWX protocol 96 recording."""

import argparse
import io
from pathlib import Path
import re
import struct

import arena
import play_local

UNIT_ORDERS = (
    "move", "attack", "build", "repair", "loadInto", "unloadAt", "reclaim", "attackMove",
    "loadUp", "patrol", "guard", "guardAt", "touchTarget", "follow", "triggerAction",
    "triggerActionWhenInRange", "setPassiveTarget",
)


def fields(stream, layout):
    return struct.unpack(">" + layout, stream.read(struct.calcsize(">" + layout)))


def value(stream, layout):
    return fields(stream, layout)[0]


def utf(stream):
    length = value(stream, "H")
    return stream.read(length).decode("utf-8", errors="replace")


def block(stream):
    name = utf(stream)
    length = value(stream, "I")
    contents = stream.read(length)
    if len(contents) != length:
        raise ValueError(f"Truncated replay block {name}")
    return name, io.BytesIO(contents)


def type_names():
    lock = arena.read(arena.ROOT / "environment.json")
    source = arena.ROOT / ".local" / "upstream" / lock["rwx"]["folder"]
    path = source / "core/src/main/java/com/corrodinggames/rts/game/units/UnitTypeEnum.java"
    content = path.read_text(encoding="utf-8")
    return re.findall(r"^    (\w+) \{ // from class: .*\.ar\.\d+", content, re.M)


def waypoint(stream, types):
    mode, kind = fields(stream, "ii")
    name = utf(stream) if kind == -2 else types[kind] if 0 <= kind < len(types) else None
    x, y, target_id, build_count, _radius, _lifetime, repeating, queued, force = fields(stream, "ffqbff???")
    action = utf(stream) if value(stream, "?") else None
    data = {
        "order": UNIT_ORDERS[mode] if 0 <= mode < len(UNIT_ORDERS) else str(mode),
        "waypoint": [x, y], "waypoint_target_id": target_id, "waypoint_queued": queued,
    }
    if name:
        data.update(build_type=name, build_count=build_count)
    if action:
        data["waypoint_action"] = action
    return data


def command(payload, types):
    tick = value(payload, "i")
    name, data = block(payload)
    if name != "c":
        raise ValueError("Missing command block")
    team, has_waypoint = fields(data, "b?")
    result = {"tick": tick, "team": team}
    if has_waypoint:
        result.update(waypoint(data, types))
    queued, stop, _legacy, _attack_mode = fields(data, "??ii")
    if value(data, "?"):
        result["rally_point"] = list(fields(data, "ff"))
    _clear, unit_count = fields(data, "?i")
    if not 0 <= unit_count <= 50000:
        raise ValueError("Bad affected-unit count")
    result["unit_ids"] = list(fields(data, "q" * unit_count))
    if value(data, "?"):
        result["source_team"] = value(data, "b")
    if value(data, "?"):
        result["action_point"] = list(fields(data, "ff"))
    result["action_target_id"] = value(data, "q")
    result["action_id"] = utf(data)
    result["keep_build_queue"] = value(data, "?")
    result.update(queued=queued, stop=stop)
    return result


def inspect(path):
    counts = play_local.replay_metadata(path)
    types = type_names()
    rows = []
    with path.open("rb") as stream:
        if utf(stream) != "rustedWarfareReplay":
            raise ValueError("Not an RWX replay")
        engine, protocol = fields(stream, "ii")
        if protocol != 96:
            raise ValueError(f"Unexpected replay protocol {protocol}")
        version = utf(stream)
        _demo = value(stream, "?")
        while True:
            name, contents = block(stream)
            if name == "end":
                break
            if name == "rc":
                rows.append(command(contents, types))
    if len(rows) != counts["commands"]:
        raise ValueError(f'Command count disagrees with trailer: {len(rows)} / {counts["commands"]}')
    return {"engine_code": engine, "protocol": protocol, "version": version,
            "native_metadata": counts, "commands": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("replay", type=Path)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    data = inspect(args.replay)
    arena.write(args.out, data)
    for side in sorted({row["team"] for row in data["commands"]}):
        print(side, sum(row["team"] == side for row in data["commands"]))


if __name__ == "__main__":
    main()
