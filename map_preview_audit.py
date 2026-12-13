"""Cross-check public spawn and resource counts independently of the runtime map loader."""
import base64
import collections
import functools
import gzip
import hashlib
import json
from pathlib import Path
import re
import struct
import xml.etree.ElementTree as ET
import zlib

ROOT = Path(__file__).resolve().parent
ASSETS = ROOT / ".local/upstream" / json.loads((ROOT / "environment.json").read_bytes())["rwx"]["folder"] / "assets"


@functools.lru_cache(maxsize=None)
def tileset(name):
    # Some bundled maps keep the author's obsolete relative directory for units.tsx and misc.tsx.
    if name.startswith("../") and Path(name).name in {"units.tsx", "misc.tsx"}:
        name = Path(name).name
    path = (ASSETS / "tilesets" / name).resolve()
    if not path.is_relative_to((ASSETS / "tilesets").resolve()):
        raise ValueError(name)
    return ET.parse(path).getroot()


def marker(item):
    props = {p.get("name"): p.get("value", "") for p in item.findall("properties/property")}
    kind = props.get("unit", props.get("customUnit", "")).lower()
    if kind == "commandcenter" and props.get("team", "").isdigit():
        return "starts"
    if "res_pool" in props:
        return "mines"


def read_public_map(name):
    """Decode the pinned skirmish maps for offline tests only. Discard all team assignments."""
    xml = ET.parse(ASSETS / "maps/skirmish" / name)
    labels = {}
    for ref in xml.findall("tileset"):
        tiles = tileset(ref.get("source")) if ref.get("source") else ref
        for tile in tiles.findall("tile"):
            label = marker(tile)
            if label:
                labels[int(ref.get("firstgid")) + int(tile.get("id"))] = label
    marks = {"starts": set(), "mines": set()}
    for layer in xml.findall("layer"):
        data = layer.find("data")
        if data.get("encoding") != "base64":
            raise ValueError(name)
        raw = base64.b64decode(data.text)
        decompress = {"gzip": gzip.decompress, "zlib": zlib.decompress, None: bytes}
        raw = decompress[data.get("compression")](raw)
        width = int(layer.get("width"))
        assert len(raw) == width * int(layer.get("height")) * 4
        for k, (gid,) in enumerate(struct.iter_unpack("<I", raw)):
            label = labels.get(gid & 0x1fffffff)
            if label:
                marks[label].add(divmod(k, width))
    counts = {label: len(coords) for label, coords in marks.items()}
    for obj in xml.findall("objectgroup/object"):
        label = marker(obj)
        if label == "starts":
            counts[label] += 1
    return counts


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def summary(rows):
    counts = collections.Counter(r["outcome"] for r in rows)
    return dict(games=len(rows), win=counts["win"], loss=counts["loss"], draw=counts["draw"],
                timeout=counts["timeout"], replay_ok=sum(r["replay_ok"] for r in rows))


def read_run(name, policy, opponents, maps, public):
    root = ROOT / "runs" / ("tide-" + name)
    plan = json.loads((root / "plan.json").read_bytes())
    report = json.loads((root / "report.json").read_bytes())
    assert plan["fingerprint"] == report["fingerprint"] and plan["maps"] == maps
    assert plan["config"]["seconds"] == 1800 and plan["config"]["verify"]
    if plan["config"].get("source"):
        training = ROOT / "overlay/core/src/main/java/com/corrodinggames/rts/game/ai/custom/training"
        assert not plan["config"]["lab"]
        def sources(directory):
            return {f.name: f.read_text(encoding="utf8") for f in directory.glob("*.java")}
        assert sources(root / "sources") == sources(training)
    expected = {(i, opp, side) for i in range(len(maps)) for opp in opponents for side in (0, 1)}
    assert len(expected) == len(plan["jobs"]) == len(report["rows"])
    samples = []
    for row in report["rows"]:
        side = row["side"]
        index = row["index"]
        mid = row["map"]
        expected.remove((mid, row["opponent"], side))
        assert row["policy"] == policy and row["seed"] == 51419 and row["income"] == 2.5
        assert row["outcome"] in ("win", "loss", "draw", "timeout")
        work = root / f"match-{index:04d}"
        text = (work / "engine.log").read_text(encoding="utf8", errors="replace")
        result = json.loads((work / "result.json").read_bytes())
        assert result["status"] == "valid" and result["map"] == "maps/skirmish/" + maps[mid]
        assert result["fog"] == "line-of-sight" and result["start_credits"] == [4000, 4000]
        factors = [1.0, 1.0]
        if policy == "plus":
            factors[side] = 1.5
        assert result["team_income_factors"] == factors
        preview = re.search(r"TIDE_PREVIEW starts=(\d+) mines=(\d+) routes=(\d+)", text)
        brief = re.search(rf"TIDE_BRIEF team={side} candidates=(\d+) adjusted=(\d+)", text)
        assert preview and brief and preview.start() < brief.start(), (name, index)
        starts, mines, routes = map(int, preview.groups())
        candidates, adjusted = map(int, brief.groups())
        assert public[mid] == dict(starts=starts, mines=mines), (name, index, public[mid], preview[0])
        assert routes == starts == candidates + 1 and 0 <= adjusted <= mines, (name, index, brief[0])
        samples.append(dict(index=index, map=mid, opponent=row["opponent"], side=side,
                            seconds=row["seconds"], outcome=row["outcome"], replay_ok=row["replay_ok"],
                            candidates=candidates, adjusted_mines=adjusted,
                            replay_sha256=sha256(work / result["replay"])))
    assert not expected
    return dict(run=name, fingerprint=plan["fingerprint"], policy=policy, summary=summary(samples),
                by_opponent={o: summary([r for r in samples if r["opponent"] == o]) for o in opponents},
                rows=samples)


def audit(apk):
    prior = json.loads((ROOT / "reports/tide-v016.json").read_bytes())
    maps = prior["maps"]
    public = [read_public_map(name) for name in maps]
    assert len(maps) == 49 and len(set(maps)) == 49
    groups = dict(maps=read_run("map17c-final", "plus", ["old", "rwx-high"], maps, public),
                  equal=read_run("map17c-equal", "new", ["old"], maps, public))
    assert groups["maps"]["fingerprint"] == groups["equal"]["fingerprint"]
    for name, group in groups.items():
        past = prior["groups"][name]
        assert past["seed"] == 51419 and past["sim_seconds"] == 1800
        older = {(r["map"], r["opponent"], r["side"]): r["outcome"] for r in past["rows"]}
        changes = collections.Counter()
        for row in group["rows"]:
            previous = older.pop((row["map"], row["opponent"], row["side"]))
            changes[previous + "_to_" + row["outcome"]] += 1
        assert not older
        group["compared_with_016"] = dict(sorted(changes.items()))
    return dict(version="0.1.7", android_sha256=sha256(apk), seed=51419, sim_seconds=1800,
                start_credits=4000, income=2.5, fog="line-of-sight", maps=maps, public_map_data=public,
                groups=groups)


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--save", type=Path)
    args = parser.parse_args()
    result = audit(args.apk)
    for k, group in result["groups"].items():
        print(k, group["summary"], group["compared_with_016"])
    if args.save:
        args.save.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n",
                             encoding="utf8", newline="\n")
