"""Prepare a local human-versus-champion duel and verify its native replay."""

import argparse
from datetime import datetime
import importlib.util
from pathlib import Path
import re
import shutil
import struct
import subprocess
import time

import arena

MAP = "maps/skirmish/[p2]Fire Bridge (2p) [by uber].tmx"
CRIMSON = "crimson:6:5:500:900"
RUN_ROOT = arena.RUNS / "human"


def cli_module(libraries):
    driver = libraries.parent / "agent-operation" / "tools" / "rwx-cli.py"
    spec = importlib.util.spec_from_file_location("local_rwx_cli", driver)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def ask(cli, port, *args):
    reply = cli.request(port, args, timeout=30)
    if reply.startswith("error:"):
        raise RuntimeError(reply)
    return reply


def prepare(directory, muted, income, *, crimson=False, tide=None, map_name=MAP):
    sdk, libraries = arena.paths()
    cli = cli_module(libraries)
    assets = libraries.parents[3] / "assets"
    if map_name not in {"maps/skirmish/" + p.name for p in (assets/"maps/skirmish").glob("*.tmx")}:
        raise FileNotFoundError(map_name)
    name = directory.name
    directory.mkdir(parents=True, exist_ok=False)
    (directory / "preferences.toml").write_text(
        '[preferences]\nslick2dFullScreen = "false"\nshowBackgroundBattleDemo = "false"\n'
        'preferredLocaleTag = "zh-CN"\nsaveMultiplayerReplays = "true"\n'
        + ('enableSounds = "false"\n' if muted else ''),
        encoding="utf-8",
    )
    port_file = directory / "rwx.port"
    policy = CRIMSON if crimson else arena.default_policy()
    difficulty = {"equal":"91", "plus":"92"}.get(tide, "90")
    if tide:
        policy = "crimson-ii-plus" if tide == "plus" else "crimson-ii"
    command = [
        str(sdk), "-Xms128m", "-Xmx2g", "-Dfile.encoding=UTF-8",
        "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
        "-Drwx.cli.terminal=false", f"-Drwx.assetsDir={assets}",
        *([] if tide else [f"-Drwai.policy.1={policy}"]), "-Drwai.peaceTicks=0",
        *(["-Drwai.crimsonLobby=true", f"-Drwai.defaultPolicy={CRIMSON}"] if crimson or tide else []),
        "-cp", str(libraries / "*"), "io.github.rwx.LocalPlayMain",
        "--window", "--render-backend=skia", "--no-steam", "--rwx-cli", f"--data-dir={directory}", f"--cli-port-file={port_file}",
    ]
    with (directory / "desktop.log").open("wb") as output:
        process = subprocess.Popen(command, cwd=directory, stdin=subprocess.DEVNULL,
                                   stdout=output, stderr=subprocess.STDOUT,
                                   creationflags=subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP)
    manifest = {"run": name, "pid": process.pid, "map": map_name, "policy": policy,
                "human_side": 0, "ai_side": 1, "engine_fingerprint": arena.engine_fingerprint(),
                "state": "starting"}
    arena.write(directory / "play.json", manifest)
    for _ in range(120):
        if process.poll() is not None:
            raise RuntimeError(f"Desktop exited ({process.returncode}); see {directory / 'desktop.log'}")
        port = cli.port_from_file(port_file)
        if port:
            break
        time.sleep(0.5)
    else:
        raise RuntimeError(f"Local command endpoint did not start; see {directory / 'desktop.log'}")
    ask(cli, port, "rwx-skirmish")
    players = ask(cli, port, "rwx-battleroom-show", "--player")
    spawns = re.findall(r"\| 出生点 (\d+)", players)
    if not spawns or spawns[0] != "1":
        raise RuntimeError(f"Could not identify the human's starting slot:\n{players}")
    for seat in spawns[1:]:
        ask(cli, port, "rwx-battleroom-set-player", "--player", seat, "--kick")
    ask(cli, port, "rwx-battleroom-select-map", "--name", map_name)
    ask(cli, port, "rwx-battleroom-settings", "--income", f"{income:.1f}", "--credits", "default",
        "--fog", "los", "--revealedMap", "false", "--startUnits", "1", "--noNukes", "false",
        "--sharedControl", "false", "--aiDifficulty", difficulty)
    ask(cli, port, "rwx-battleroom-add-ai", "--difficulty", difficulty)
    ask(cli, port, "rwx-battleroom-set-player", "--player", "2", "--switch", "B")
    room = ask(cli, port, "rwx-battleroom-show", "--player", "--currentMap", "--settings")
    replay = ask(cli, port, "rwx-game-replay-status")
    seats = re.findall(r"\| 阵营 ([AB]) \| 出生点 (\d+)", room)
    if (seats != [("A", "1"), ("B", "2")] or (map_name == MAP and "Fire Bridge" not in room)
            or (tide and (f"({difficulty})" not in room or "II" not in room))
            or (crimson and not re.search(r"AI 2 - [^\n]*(?:Crimson Tide|赤潮)", room))
            or f"(--income): {income:.1f}" not in room or "armedForNextMatch: true" not in replay):
        raise RuntimeError(f"Unexpected lobby or unarmed replay:\n{room}\n{replay}")
    manifest.update(state="ready", rules={"income": income, "starting_credits": 4000, "fog": "line-of-sight",
                                          "peace_seconds": 0, "initial_units": 1,
                                          "ai_income_factor": 1.5 if tide=="plus" else 1.0},
                    room=room, replay_armed=True)
    arena.write(directory / "play.json", manifest)
    print(directory, room, replay, sep="\n", flush=True)


def replay_metadata(path):
    with path.open("rb") as stream:
        size = stream.seek(0, 2)
        if size < 64:
            raise ValueError("Replay header or footer is incomplete")
        stream.seek(max(0, size - 4096))
        trailer = stream.read()
    label = b"endReplayMetaData"
    prefix = struct.pack(">H", len(label)) + label
    start = trailer.rfind(prefix)
    if start < 9 or not trailer[:start].endswith(b"\x00\x03end\x00\x00\x00\x00"):
        raise ValueError("Replay has not been finalized")
    offset = start + len(prefix)
    (length,) = struct.unpack_from(">I", trailer, offset)
    if offset + 4 + length != len(trailer):
        raise ValueError("Replay footer does not match the file length")
    version, tick, millis, commands, resyncs = struct.unpack_from(">Biiii", trailer, offset + 4)
    if version != 0 or tick <= 0 or commands < 1:
        raise ValueError("Incomplete or unsupported replay metadata")
    return {"ticks": tick, "game_millis": millis, "commands": commands, "resyncs": resyncs}


def verify(directory, filename):
    directory = directory.resolve()
    if filename != Path(filename).name or not filename.endswith(".replay"):
        raise ValueError("Specify a replay filename from the match's replays directory")
    original = directory / "replays" / filename
    metadata = replay_metadata(original)
    review = directory / "review"
    copied = review / "replays" / filename
    copied.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(original, copied)
    result = {**metadata, "replay": f"replays/{filename}"}
    result["native_verified"] = arena.verify_replay(review, result, trace=True)
    arena.write(review / "replay.json", result)
    print(result, flush=True)
    return int(not result["native_verified"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("start", "status", "verify"))
    parser.add_argument("--run", default=datetime.now().strftime("duel-%Y%m%d-%H%M%S"))
    parser.add_argument("--income", type=float, default=1.0)
    parser.add_argument("--smoke", action="store_true", help="Start the desktop with sounds muted")
    opponent = parser.add_mutually_exclusive_group()
    opponent.add_argument("--crimson", action="store_true", help="Play against Crimson Tide in a separate lobby")
    opponent.add_argument("--tide", choices=["equal","plus"], help="Crimson II with regular or 1.5x AI income")
    parser.add_argument("--map", default=MAP, help="Built-in skirmish map, or unique fragment of its file name")
    parser.add_argument("--choose-map", action="store_true", help="Pick a map by number before opening the lobby")
    parser.add_argument("--replay")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_-]+", args.run):
        parser.error("Use a filename-safe run name")
    directory = RUN_ROOT / args.run
    if args.command == "start":
        if not 0.1 <= args.income <= 100 or args.income != round(args.income, 1):
            parser.error("Income must be 0.1–100 with at most one decimal digit")
        maps = ["maps/skirmish/" + p.name for p in (arena.paths()[1].parents[3]/"assets/maps/skirmish").glob("*.tmx")]
        matches = [m for m in maps if args.map.casefold() in m.casefold()]
        if args.choose_map:
            maps.sort()
            for i, filename in enumerate(maps, 1):
                print(f"{i:2}  {Path(filename).stem}")
            selection = input("Map number [Enter = Fire Bridge]: ").strip()
            if selection:
                if not selection.isdecimal() or not 1 <= int(selection) <= len(maps):
                    parser.error("Select a number from the map list")
                matches = [maps[int(selection)-1]]
        if len(matches) != 1:
            parser.error("Use a unique map name. Matches: " + ", ".join(matches))
        prepare(directory, args.smoke, args.income, crimson=args.crimson, tide=args.tide, map_name=matches[0])
        return 0
    if args.command == "verify":
        if not args.replay:
            parser.error("Specify --replay in verify mode")
        return verify(directory, args.replay)
    cli = cli_module(arena.paths()[1])
    port = cli.discover(port_file=directory / "rwx.port")
    print(ask(cli, port, "rwx-game-replay-status"), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
