"""Verify one of the published, artificial arena fixtures with the native replay reader."""
import argparse
import gzip
import hashlib
from pathlib import Path
import tempfile
import shutil

import arena
from play_local import replay_metadata


def listed(root, manifest="SHA256SUMS.txt"):
    result={}
    for entry in (root/manifest).read_text().splitlines():
        digest, name=entry.split(maxsplit=1)
        result[Path(name).name]=digest
    return result


def extract_gzip(source, destination, expected, limit=32*1024*1024):
    digest=hashlib.sha256()
    written=0
    with gzip.open(source,"rb") as archive, destination.open("xb") as output:
        while block:=archive.read(65536):
            written+=len(block)
            if written>limit:
                raise ValueError("uncompressed replay exceeded the archived size limit")
            digest.update(block)
            output.write(block)
    if digest.hexdigest()!=expected:
        raise RuntimeError("native replay bytes differ from their original checksum")


def verify(name):
    source=arena.ROOT/"reports/rebuild/replays"
    known=listed(source)
    if name not in known:
        raise ValueError("select an archived replay by its file name")
    replay=source/name
    with replay.open("rb") as f:
        if hashlib.file_digest(f,"sha256").hexdigest()!=known[name]:
            raise RuntimeError("archived replay does not match its manifest")
    compressed=name.endswith(".replay.gz")
    if not (compressed or name.endswith(".replay")):
        raise ValueError("unsupported replay extension")
    native_name=name.removesuffix(".gz") if compressed else name
    with arena.coordinator_lock(arena.ROOT/".local"):
        arena.RUNS.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=arena.RUNS, prefix="verify-published-") as path:
            work=Path(path).resolve()
            (work/"replays").mkdir()
            copied=work/"replays"/native_name
            if compressed:
                original=listed(source,"RAW-REPLAY-SHA256SUMS.txt")[name]
                extract_gzip(replay,copied,original)
            else:
                shutil.copyfile(replay,copied)
            result=replay_metadata(copied)
            result["replay"]=f"replays/{native_name}"
            ok=arena.verify_replay(work,result)
    print(f"{name}: sha256 matched, native reader accepted={ok}, ticks={result['ticks']}")
    return int(not ok)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("name")
    raise SystemExit(verify(parser.parse_args().name))
