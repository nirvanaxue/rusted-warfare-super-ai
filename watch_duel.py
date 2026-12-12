"""One-shot recorder handoff for a single local duel. Never issues gameplay orders."""
import argparse
import ctypes
import json
from pathlib import Path
import re
import sys
import time
import traceback

import arena
import play_local


def snapshot(reply):
    return dict(re.findall(r"^([a-zA-Z]+): (.*)$", reply, re.MULTILINE))


def battle(reply):
    payload, _ = json.JSONDecoder().raw_decode(reply.lstrip())
    state = payload["battle"]
    return {k: state[k] for k in ("tick", "gameTimeMillis", "controlledTeam", "outcome")}


def write_state(d, state, **details):
    record = {"state": state, **details}
    for attempt in range(6):
        try:
            arena.write(d / "monitor.json", record)
            return
        except PermissionError:
            if attempt == 5:
                raise
            time.sleep(.25)


def completed(source):
    try:
        return play_local.replay_metadata(source)
    except (OSError, ValueError):
        return None


def exited(pid):
    # A live session can pause for a long time. Wall-clock time is never a result.
    lib = ctypes.WinDLL("kernel32", use_last_error=True)
    lib.OpenProcess.restype = ctypes.c_void_p
    handle = lib.OpenProcess(0x100000, False, pid)
    if not handle:
        return ctypes.get_last_error() == 87
    try:
        return lib.WaitForSingleObject(ctypes.c_void_p(handle), 0) == 0
    finally:
        lib.CloseHandle(ctypes.c_void_p(handle))


def wait_for_recording(d, info):
    cli = play_local.cli_module(arena.paths()[1])
    port_file = d / "rwx.port"
    port = int(port_file.read_text(encoding="ascii").strip()) if port_file.exists() else None
    source = None
    final = {}
    active = False
    last_write = 0
    last_status = 0
    next_stop = 0
    ended_at = None

    def request(*args):
        if not port or int(port_file.read_text(encoding="ascii").strip()) != port:
            raise RuntimeError("The dedicated lobby endpoint changed")
        return cli.request(port, list(args), timeout=5)

    while True:
        if source is None:
            files = sorted((d / "replays").glob("*.replay"), key=lambda f: f.stat().st_ctime_ns)
            if files:
                source = files[0]
        if source is not None and completed(source):
            return source, final
        now = time.monotonic()
        if exited(info["pid"]):
            if ended_at is None:
                ended_at = now
            if now - ended_at > 6:
                write_state(d, "closed_without_replay" if source is None else "incomplete_replay",
                            file=source.name if source else None, **final)
                return None, final
            time.sleep(.5)
            continue
        if source is None and now - last_status < 20:
            time.sleep(1)
            continue
        try:
            status = snapshot(request("rwx-game-replay-status"))
            last_status = now
            if status.get("recording") == "true":
                filename = status["file"]
                if Path(filename).name != filename or not filename.endswith(".replay"):
                    raise ValueError("Invalid recording name")
                if source is None:
                    source = d / "replays" / filename
                if filename != source.name:
                    write_state(d, "recording_changed", file=source.name)
                    return None, final
                if now - last_write >= 12 or not active:
                    write_state(d, "recording", file=filename, tick=int(status["tick"]),
                                commands=int(status["commands"]))
                    last_write = now
                active = True
                # Discard economic and unit details. Only the human's terminal result matters.
                reply = request("rwx-game-state", "--summary", "--json", "--no-events")
                state = battle(reply)
                if (state["controlledTeam"] == info["human_side"] and state["tick"] > 0
                        and state["outcome"] in ("victory", "defeat") and now >= next_stop):
                    final = state
                    check = snapshot(request("rwx-game-replay-status"))
                    if (check.get("recording") == "true" and check.get("file") == source.name
                            and int(check["tick"]) >= state["tick"]):
                        next_stop = now + 5
                        message = request("rwx-game-replay-stop")
                        (d / "replay-finalize.txt").write_text(message, encoding="utf-8")
                        write_state(d, "finalizing", file=filename, **state)
                        continue
            elif source is None and status.get("armedForNextMatch") == "true":
                write_state(d, "armed", pid=info["pid"], run=d.name)
            elif active and status.get("gameActive") == "false":
                if ended_at is None:
                    ended_at = now
                elif now - ended_at > 8:
                    write_state(d, "incomplete_replay", file=source.name, **final)
                    return None, final
            elif not active and status.get("gameActive") == "true" and status.get("replaying") == "false":
                write_state(d, "not_recording", tick=status.get("tick"))
        except (OSError, KeyError, ValueError) as exc:
            if now - last_write > 12:
                write_state(d, "retrying", reason=str(exc))
                last_write = now
        time.sleep(3 if active else 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_-]+", args.run):
        parser.error("Invalid run name")
    d = play_local.RUN_ROOT / args.run
    info = arena.read(d / "play.json")
    if info["run"] != d.name or not info.get("replay_armed"):
        raise RuntimeError("Expected a local recorded duel")
    try:
        source, result = wait_for_recording(d, info)
        if source is None:
            return 1
        write_state(d, "checking", file=source.name, **result)
        if info["engine_fingerprint"] != arena.engine_fingerprint():
            raise RuntimeError("Engine build changed since the lobby opened. Replay preserved.")
        if play_local.verify(d, source.name):
            write_state(d, "verification_failed", file=source.name, **result)
            return 1
        from learn_duel import review
        write_state(d, "verified", file=source.name, **result)
        summary = review(d, result)
        write_state(d, "reviewed", file=source.name, **result, human_orders=summary["human_orders"],
                    report="review/duel-review.md", native_verified=True)
        return 0
    except Exception as exc:
        write_state(d, "error", reason=str(exc))
        traceback.print_exc()
        return 1


if __name__ == "__main__":
    sys.exit(main())
