"""Build the pinned RWX Linux x86-64 headless distribution in .local/."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import tempfile
from urllib.parse import urlsplit
from urllib.request import getproxies

from arena import ROOT, coordinator_lock, engine_fingerprint, read, write


LOCAL = ROOT / ".local"
DOWNLOADS = LOCAL / "downloads"
TOOLCHAINS = LOCAL / "toolchains"
UPSTREAM = LOCAL / "upstream"
CATALOG = Path("core/src/main/java/com/corrodinggames/rts/game/ai/custom/CustomAiCatalog.java")
ANCHOR = "                CustomHighAiStrategy.definition(),"
ENTRY = "                com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.definition(),"
ARENA_ENTRY = "                com.corrodinggames.rts.game.ai.custom.training.ArenaAllocator.definition(),"


def download(name, url, checksum, offline):
    archive = DOWNLOADS / name

    def verified(path):
        if not path.is_file():
            return False
        if checksum is None:
            return True
        with path.open("rb") as stream:
            return hashlib.file_digest(stream, "sha256").hexdigest() == checksum

    if verified(archive):
        return archive
    if offline:
        raise RuntimeError(f"Missing or invalid offline archive: {archive}")
    partial = archive.with_suffix(archive.suffix + ".partial")
    subprocess.run(["curl", "-fsSL", "--retry", "2", "--connect-timeout", "20",
                    "--max-time", "900", "-o", str(partial), url], check=True)
    if not verified(partial):
        raise RuntimeError(f"SHA-256 mismatch: {partial}")
    partial.replace(archive)
    return archive


def install_tool(spec, command, archive_name, offline):
    folder = TOOLCHAINS / spec["folder"]
    executable = folder / "bin" / command
    if executable.is_file() and os.access(executable, os.X_OK):
        return executable
    archive = download(archive_name, spec["url"], spec["sha256"], offline)
    with tempfile.TemporaryDirectory(dir=TOOLCHAINS) as staging:
        staging = Path(staging)
        unpack = ["unzip", "-q", str(archive), "-d", str(staging)] if archive.suffix == ".zip" else [
            "tar", "-xzf", str(archive), "-C", str(staging),
        ]
        subprocess.run(unpack, check=True)
        (staging / folder.name).rename(folder)
    if not os.access(executable, os.X_OK):
        raise RuntimeError(f"Expected an executable at {executable}")
    return executable


def verify_source(source):
    subprocess.run([sys.executable, str(ROOT / "verify_upstream.py"), str(source)], check=True)


def prepare_source(spec, offline):
    source = UPSTREAM / spec["folder"]
    revision = spec["revision"]
    marker = source / ".rwai-verified"
    if marker.is_file() and marker.read_text(encoding="ascii").strip() == revision:
        return source
    if source.exists():
        verify_source(source)
    else:
        url = f"https://codeload.github.com/{spec['repo']}/tar.gz/{revision}"
        archive = download(f"rwx-{revision[:7]}.tar.gz", url, None, offline)
        with tempfile.TemporaryDirectory(dir=UPSTREAM) as staging:
            staging = Path(staging)
            subprocess.run(["tar", "-xzf", str(archive), "-C", str(staging),
                            "--exclude=*/web"], check=True)
            unpacked = staging / f"{spec['repo'].split('/')[1]}-{revision}"
            verify_source(unpacked)
            unpacked.rename(source)
    marker.write_text(revision + "\n", encoding="ascii")
    return source


def gradle_proxy_flags():
    # Gradle's JVM uses system properties for proxies, unlike curl.
    flags = []
    proxies = getproxies()
    for scheme in ("http", "https"):
        url = proxies.get(scheme)
        if not url:
            continue
        proxy = urlsplit(url)
        if proxy.scheme != "http" or not proxy.hostname or proxy.username or proxy.password:
            continue
        flags += [f"-D{scheme}.proxyHost={proxy.hostname}",
                  f"-D{scheme}.proxyPort={proxy.port or 80}"]
    bypass = [host.strip().lstrip(".") for host in proxies.get("no", "").split(",")]
    bypass = [name for host in bypass if host and "/" not in host for name in (host, "*." + host)]
    if flags and bypass:
        flags.append("-Dhttp.nonProxyHosts=" + "|".join(bypass))
    trust_store = Path("/etc/ssl/certs/java/cacerts")
    existing_options = " ".join(os.environ.get(key, "") for key in
                                ("JAVA_OPTS", "JAVA_TOOL_OPTIONS", "GRADLE_OPTS"))
    if flags and trust_store.is_file() and "javax.net.ssl.trustStore" not in existing_options:
        flags.append(f"-Djavax.net.ssl.trustStore={trust_store}")
    return flags


def build(offline, skip_build):
    lock = read(ROOT / "environment.json")
    jdk = read(ROOT / "environment-linux.json")["jdk"]

    with coordinator_lock(LOCAL):
        for directory in (DOWNLOADS, TOOLCHAINS, UPSTREAM):
            directory.mkdir(exist_ok=True)
        java = install_tool(jdk, "java", jdk["archive"], offline)
        gradle = install_tool(lock["gradle"], "gradle", f"{lock['gradle']['folder']}-bin.zip", offline)
        source = prepare_source(lock["rwx"], offline)
        if skip_build:
            return
        shutil.copytree(ROOT / "overlay", source, dirs_exist_ok=True)
        applied_overlay = {}
        # Hash what is now installed in the native tree, not the Git HEAD
        # someone might advance while Gradle compiles.
        overlays=ROOT / "overlay"
        for file in sorted(overlays.rglob("*")):
            if file.is_file():
                relative=file.relative_to(overlays).as_posix()
                applied_overlay[relative]=hashlib.sha256((source/relative).read_bytes()).hexdigest()
        catalog = source / CATALOG
        content = catalog.read_text(encoding="utf-8")
        if ENTRY not in content:
            if content.count(ANCHOR) != 1:
                raise RuntimeError("Custom AI catalog differs from the pinned source")
            content = content.replace(ANCHOR, ENTRY + "\n" + ANCHOR)
        if ARENA_ENTRY not in content:
            content = content.replace(ENTRY, ARENA_ENTRY + "\n" + ENTRY)
        catalog.write_text(content, encoding="utf-8")

        environment = {**os.environ, "JAVA_HOME": str(java.parents[1]),
                       "GRADLE_USER_HOME": str(LOCAL / "gradle-home"),
                       "ANDROID_USER_HOME": str(LOCAL / "android-home")}
        Path(environment["ANDROID_USER_HOME"]).mkdir(exist_ok=True)
        flags = ["--offline"] if offline else gradle_proxy_flags()
        subprocess.run([str(gradle), "--no-daemon", "--console=plain", "--max-workers=2",
                        "-Pkotlin.compiler.execution.strategy=in-process", *flags,
                        ":desktop:headlessDist"], cwd=source, env=environment, check=True)
        write(LOCAL/"engine-build-source.json", {"engine":engine_fingerprint(), "applied_overlay":applied_overlay,
                                                   "native_registry_sha256":hashlib.sha256(catalog.read_bytes()).hexdigest()})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="Use cached archives and Gradle dependencies")
    parser.add_argument("--skip-build", action="store_true", help="Install toolchains and verify the upstream source")
    options = parser.parse_args()
    if platform.system() != "Linux" or platform.machine() != "x86_64":
        parser.error("The Linux toolchain lock is for x86-64.")
    try:
        build(options.offline, options.skip_build)
    except (RuntimeError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
