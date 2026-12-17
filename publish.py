"""Publish a tested Crimson Android release to the existing project repository."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
import zipfile

import backup


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def prepare(version, apk, revision, directory):
    directory.mkdir(parents=True, exist_ok=True)
    report = "tide-v" + version.replace(".", "")
    data = json.loads(backup.git("show", f"{revision}:reports/{report}.json"))
    if data["version"] != version or digest(apk) != data["android_sha256"]:
        raise ValueError("APK version or SHA-256 differs from the committed test report")
    package = directory / f"RW1.15-CrimsonTide-v{version}.apk"
    if package.resolve() != apk.resolve():
        shutil.copyfile(apk, package)
    if digest(package) != data["android_sha256"]:
        raise ValueError("Staged APK checksum mismatch")
    with zipfile.ZipFile(package) as app:
        private = (".replay", ".replay.part", ".rwsave", ".p12", ".jks", ".keystore", ".dpapi", "drill.tsv")
        if app.testzip() or "AndroidManifest.xml" not in app.namelist() or any(
                name.lower().endswith(private) for name in app.namelist()):
            raise ValueError("Invalid APK or private file detected")

    summary = directory / f"{report}.md"
    summary.write_bytes(backup.git("show", f"{revision}:reports/{summary.name}"))
    series = "III" if version.startswith("0.2.") else "II"
    source = directory / f"Crimson-Tide-{series}-v{version}-source.zip"
    prefix = f"Crimson-Tide-{series}-{version}/"
    entries = {prefix + e["path"]: e["sha"] for e in backup.tracked_files(revision)}
    backup.git("archive", "--format=zip", "--prefix=" + prefix, "--output", str(source), revision)
    with zipfile.ZipFile(source) as archive:
        if {n for n in archive.namelist() if not n.endswith("/")} != set(entries):
            raise ValueError("Source archive file list differs from the Git commit")
        for name, blob in entries.items():
            content = archive.read(name)
            if hashlib.sha1(f"blob {len(content)}\0".encode() + content).hexdigest() != blob:
                raise ValueError(f"Source archive differs from Git at {name}")
    assets = [package, source, summary]
    sums = directory / "SHA256SUMS.txt"
    sums.write_text("".join(f"{digest(f)}  {f.name}\n" for f in assets), encoding="ascii", newline="\n")
    print(sums.read_text(encoding="ascii"), flush=True)
    return [*assets, sums]


def lookup(tag):
    for release in backup.api("/releases?per_page=100"):
        if release["tag_name"] == tag:
            return release
    return backup.api("/releases/tags/" + tag, missing_ok=True)


def matches(asset, path):
    return (asset["state"] == "uploaded" and asset["size"] == path.stat().st_size
            and asset["digest"] == "sha256:" + digest(path))


def upload(release, path):
    for attempt in range(4):
        existing = next((a for a in release["assets"] if a["name"] == path.name), None)
        if existing:
            if matches(existing, path):
                return release
            raise RuntimeError(f"Conflicting release asset: {path.name}")
        if not release["draft"] or attempt == 3:
            raise RuntimeError(f"Missing release asset: {path.name}")
        print(f"Uploading {path.name}", flush=True)
        proc = subprocess.run(["gh", "release", "upload", release["tag_name"], str(path),
                               "--repo", backup.REPO.removeprefix("repos/")], timeout=600)
        if proc.returncode:
            time.sleep(2)
        release = backup.api(f"/releases/{release['id']}")


def publish(version, apk, title, notes, check_only=False, *, public=False, preview=False):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Expected a numeric x.y.z version")
    tag = "train-v" + version
    revision = backup.git("rev-parse", "HEAD").decode().strip()
    directory = backup.ROOT / ".local" / ("release-" + tag)
    assets = prepare(version, apk, revision, directory)
    if check_only:
        return

    previous_latest = backup.api("/releases/latest")["id"] if preview else None
    receipt = backup.backup(tag, revision, public=public)
    (directory / "receipt.json").write_text(json.dumps(receipt, indent=2), encoding="utf8")
    release = lookup(tag)
    if release is None:
        release = backup.api("/releases", "POST", {
            "tag_name": tag, "target_commitish": receipt["remote_commit"], "draft": True,
            "name": title if preview else f"{title} · {tag}", "body": notes, "prerelease": preview,
        })
    if release["tag_name"] != tag or bool(release["prerelease"]) != preview:
        raise RuntimeError("Unexpected release metadata")
    for path in assets:
        release = upload(release, path)
    if {a["name"] for a in release["assets"]} != {f.name for f in assets}:
        raise RuntimeError("Unexpected files attached to the release")
    for ref in ("heads/main", "tags/" + tag):
        if backup.api("/git/ref/" + ref)["object"]["sha"] != receipt["remote_commit"]:
            raise RuntimeError(f"Remote {ref} changed during upload")
    if release["draft"]:
        backup.check_visibility(public)
        backup.api(f"/releases/{release['id']}", "PATCH",
                   {"draft": False, "make_latest": "false" if preview else "true", "prerelease": preview})
    live = backup.api("/releases/tags/" + tag if preview else "/releases/latest")
    if live["id"] != release["id"] or live["tag_name"] != tag or live["draft"] or bool(live["prerelease"]) != preview:
        raise RuntimeError("Release differs from the published tag")
    if preview and backup.api("/releases/latest")["id"] != previous_latest:
        raise RuntimeError("Stable release changed during preview publication")
    actual = {a["name"]: a for a in live["assets"]}
    if set(actual) != {f.name for f in assets} or not all(matches(actual[f.name], f) for f in assets):
        raise RuntimeError("Published asset verification failed")
    (directory / "publication.json").write_text(json.dumps(live, ensure_ascii=False, indent=2), encoding="utf8")
    print(live["html_url"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version")
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--title", default="赤潮 II")
    parser.add_argument("--notes", type=Path, required=True)
    parser.add_argument("--check-only", action="store_true", help="Package and validate locally without publishing")
    parser.add_argument("--preview", action="store_true", help="Publish a prerelease and retain the current stable release")
    parser.add_argument("--public", action="store_true",
                        help="Expect an already-public repository for this release. Does not change visibility.")
    args = parser.parse_args()
    publish(args.version, args.apk, args.title, args.notes.read_text(encoding="utf-8-sig"),
            args.check_only, public=args.public, preview=args.preview)
