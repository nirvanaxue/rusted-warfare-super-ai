"""Verify one of the published, artificial arena fixtures with the native replay reader."""
import argparse
import hashlib
from pathlib import Path
import tempfile
import shutil

import arena
from play_local import replay_metadata


def listed(root):
    result={}
    for entry in (root/"SHA256SUMS.txt").read_text().splitlines():
        digest, name=entry.split(maxsplit=1)
        result[Path(name).name]=digest
    return result


def verify(name):
    source=arena.ROOT/"reports/rebuild/replays"
    known=listed(source)
    if name not in known:
        raise ValueError("select an archived replay by its file name")
    replay=source/name
    with replay.open("rb") as f:
        if hashlib.file_digest(f,"sha256").hexdigest()!=known[name]:
            raise RuntimeError("archived replay does not match its manifest")
    result=replay_metadata(replay)
    with arena.coordinator_lock(arena.ROOT/".local"):
        arena.RUNS.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=arena.RUNS, prefix="verify-published-") as path:
            work=Path(path).resolve()
            (work/"replays").mkdir()
            shutil.copyfile(replay,work/"replays"/name)
            result["replay"]=f"replays/{name}"
            ok=arena.verify_replay(work,result)
    print(f"{name}: sha256 matched, native reader accepted={ok}, ticks={result['ticks']}")
    return int(not ok)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("name")
    raise SystemExit(verify(parser.parse_args().name))
