"""Back up committed project files to the existing project repository via GitHub CLI."""

import argparse
import base64
import json
from pathlib import Path
import subprocess
import sys
import time


ROOT = Path(__file__).resolve().parent
REPO = "repos/nirvanaxue/rusted-warfare-super-ai"
RECEIPT = ROOT / ".local" / "backup.json"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def api(path, method="GET", data=None, missing_ok=False):
    arguments = ["gh", "api", f"{REPO}{path}", "--method", method]
    body = None
    if data is not None:
        arguments.extend(("--input", "-"))
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
    for attempt in range(4):
        output = subprocess.run(arguments, input=body, capture_output=True, cwd=ROOT, check=False)
        # Reads and content-addressed objects are safe to retry after a lost response.
        if not output.returncode or (method != "GET" and path not in ("/git/blobs", "/git/trees")):
            break
        if b"HTTP 4" in output.stderr or attempt == 3:
            break
        time.sleep(1 + attempt)
    if output.returncode:
        error = output.stderr.decode("utf-8", errors="replace").strip()
        if missing_ok and ("HTTP 404" in error or "HTTP 409" in error):
            return None
        raise RuntimeError(f"GitHub {method} {path}: {error}")
    return json.loads(output.stdout)


def tagged_commit(tag, sha):
    path = "/git/ref/tags/" + tag
    existing = api(path, missing_ok=True)
    if existing is None:
        api("/git/refs", "POST", {"ref": "refs/tags/" + tag, "sha": sha})
    if api(path)["object"]["sha"] != sha:
        raise RuntimeError(f"Tag {tag} already points at a different commit")


def tracked_files(revision):
    tree = []
    tracked = git("ls-tree", "-rz", revision)
    for row in tracked.rstrip(b"\x00").split(b"\x00"):
        metadata, name = row.decode("utf-8").split("\t", 1)
        mode, kind, sha = metadata.split()
        if kind != "blob" or mode != "100644":
            raise RuntimeError(f"Unexpected tracked object {mode} {kind} {name}")
        if (name.startswith((".local/", "runs/")) or Path(name).name == ".env"
                or name.lower().endswith((".replay", ".replay.part", ".jar", ".zip", ".log", ".rwsave",
                                          ".apk", ".jks", ".key", ".p12", ".keystore", ".dpapi", ".idsig", "drill.tsv"))):
            raise RuntimeError(f"Refusing to back up local artifact {name}")
        tree.append({"path": name, "type": kind, "mode": mode, "sha": sha})
    return tree


def commit_files(revision, parent_tree):
    tree = tracked_files(revision)
    remote = api(f"/git/trees/{parent_tree}?recursive=1")
    known = {entry["sha"] for entry in remote["tree"] if entry["type"] == "blob"}
    for entry in tree:
        sha = entry["sha"]
        if sha in known:
            continue
        payload = git("cat-file", "blob", sha)
        stored = api("/git/blobs", "POST", {
            "encoding": "base64",
            "content": base64.b64encode(payload).decode("ascii"),
        })
        if stored["sha"] != sha:
            raise RuntimeError(f"Blob checksum mismatch for {entry['path']}")
        known.add(sha)
    return tree


def check_visibility(public=False):
    repo = api("")
    expected = "public" if public else "private"
    if repo["full_name"] != REPO.removeprefix("repos/") or repo["visibility"] != expected:
        raise RuntimeError(f"Expected the existing {expected} project repository. Check the target before publishing.")


def backup(tag, revision="HEAD", *, public=False):
    check_visibility(public)
    local_sha = git("rev-parse", revision).decode().strip()
    tree_sha = git("rev-parse", local_sha + "^{tree}").decode().strip()
    branch = "/git/ref/heads/main"
    previous = api(branch, missing_ok=True)
    if previous is None:
        if public:
            raise RuntimeError("A public release needs an existing main branch")
        api("/contents/README.md", "PUT", {
            "branch": "main",
            "message": "Initialize private project backup",
            "content": base64.b64encode(git("cat-file", "blob", "HEAD:README.md")).decode("ascii"),
        })
        previous = api(branch)
    parent = previous["object"]["sha"]
    remote_tree = api("/git/commits/" + parent)["tree"]["sha"]
    if tag:
        existing = api("/git/ref/tags/" + tag, missing_ok=True)
        if existing and (existing["object"]["sha"] != parent or remote_tree != tree_sha):
            raise RuntimeError(f"Tag {tag} already exists on another snapshot")
    if remote_tree != tree_sha:
        receipt = json.loads(RECEIPT.read_bytes()) if RECEIPT.exists() else None
        if receipt is not None and receipt["remote_commit"] != parent:
            raise RuntimeError("Remote main moved outside the backup tool. Inspect before replacing its tree.")
        if receipt is None:
            files = api("/git/trees/" + remote_tree)["tree"]
            if len(files) != 1 or files[0]["path"] != "README.md":
                raise RuntimeError("Remote main already contains a project and has no local backup receipt")
        remote_tree = api("/git/trees", "POST", {"tree": commit_files(local_sha, remote_tree)})["sha"]
        if remote_tree != tree_sha:
            raise RuntimeError("Remote tree differs from the committed local tree")
        message = git("log", "-1", "--format=%B", local_sha).decode("utf-8").strip()
        remote_sha = api("/git/commits", "POST", {
            "message": f"{message}\n\nLocal-Commit: {local_sha}",
            "tree": tree_sha,
            "parents": [parent],
        })["sha"]
        api("/git/refs/heads/main", "PATCH", {"sha": remote_sha, "force": False})
    else:
        remote_sha = parent
    if api(branch)["object"]["sha"] != remote_sha or api("/git/commits/" + remote_sha)["tree"]["sha"] != tree_sha:
        raise RuntimeError("Remote ref verification failed")
    result = {"local_commit": local_sha, "remote_commit": remote_sha, "tree": tree_sha, "tag": tag}
    RECEIPT.parent.mkdir(parents=True, exist_ok=True)
    RECEIPT.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    if tag:
        tagged_commit(tag, remote_sha)
    print(json.dumps(result, indent=2))
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", help="Create a lightweight tag on the verified remote commit")
    args = parser.parse_args()
    try:
        backup(args.tag)
    except (OSError, ValueError, RuntimeError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
