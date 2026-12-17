"""Prepare a standalone Android tree from a pinned RWX checkout and a local 1.15 APK."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / ".local"
VERSION = "ct024-release"
DEST = LOCAL / VERSION
BASE = DEST / "stage" / "rwx"
UP = LOCAL / "upstream" / json.loads((ROOT / "environment.json").read_text())["rwx"]["folder"]
SOURCE_SHA = "60e05a1fd3d8de493521cfeffaca1a7e66082335de994a68bc711f9930903287"


def prepare(apk):
    if not (UP / ".rwai-verified").exists() or not (UP / "core/src/main/java/com/corrodinggames/rts/game/ai/custom/training/TidePlan.java").is_file():
        raise SystemExit("Run bootstrap.ps1 to build and register the pinned desktop engine first.")
    if hashlib.sha256(apk.read_bytes()).hexdigest() != SOURCE_SHA:
        raise SystemExit("Expected the pinned unmodified RW1.15.apk. Check the input SHA-256.")
    if BASE.exists() or (DEST / "rwx").exists():
        raise SystemExit("Existing mobile workspace detected. Use a fresh source checkout for this build.")
    patch = ROOT / "android/platform.patch"
    # Only the Android base files that are changed by the patch go into the staging area.
    for line in patch.read_text(encoding="utf8").splitlines():
        if not line.startswith("diff --git a/"):
            continue
        rel = line[13:].split(" b/")[0]
        if not rel.startswith(("core/src/", "ui/src/", "android/")) or ".." in Path(rel).parts:
            raise ValueError(rel)
        original = UP / rel
        if original.exists():
            (BASE / rel).parent.mkdir(parents=True, exist_ok=True)
            (BASE / rel).write_bytes(original.read_bytes().replace(b"\r\n", b"\n"))
    # An extracted source ZIP may itself be inside another checkout. Prevent git apply
    # from silently treating its paths as relative to that outer repository.
    subprocess.run(["git", "apply", "--whitespace=nowarn", "--directory="+BASE.relative_to(ROOT).as_posix(),
                    str(patch)], cwd=ROOT, check=True,
                   env={**os.environ, "GIT_CEILING_DIRECTORIES": str(ROOT.parent)})
    helpers = "core/src/main/kotlin/io/github/rwx/app/BattleRoomHelpers.kt"
    shutil.copyfile(UP / helpers, BASE / helpers)
    dest = DEST / "rwx"
    def ignore(directory, names):
        omit = {".gradle", ".kotlin", ".git", ".idea", "local.properties", "web"}
        if "src" not in Path(directory).relative_to(UP).parts:
            omit.add("build")
        return omit.intersection(names)
    shutil.copytree(UP, dest, ignore=ignore)
    shutil.copytree(BASE, dest, dirs_exist_ok=True)
    manifest = {}
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if name.endswith("/") or ".." in Path(name).parts:
                continue
            if name.startswith(("assets/units/", "assets/maps/", "assets/music/", "assets/tilesets/",
                                "assets/shaders/", "assets/builtin_mods/", "assets/builtin_mods_enabled/")):
                rel = name
            elif name.startswith("res/drawable/"):
                rel = "assets/drawable/" + Path(name).name
            elif name.startswith("res/raw/"):
                rel = "assets/sounds/" + Path(name).name
            else:
                continue
            file = dest / rel
            data = z.read(name)
            if name.endswith(".png") and data[16:24] != file.read_bytes()[16:24]:
                continue
            file.write_bytes(data)
            manifest[rel] = dict(source=name, sha256=hashlib.sha256(data).hexdigest())
    (DEST / "asset-map.json").write_text(json.dumps(manifest, indent=2), encoding="utf8")
    shutil.copyfile(ROOT / "android/compact.py", DEST / "compact.py")
    subprocess.run([sys.executable, "-X", "utf8", ROOT / "tide_android.py"], cwd=ROOT, check=True)
    print(f"Prepared {dest} with {len(manifest)} source assets.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    prepare(parser.parse_args().apk.resolve())
