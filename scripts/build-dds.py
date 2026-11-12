#!/usr/bin/env python3
"""Build the pinned DDS Java/FFM jar with an embedded Linux native library."""

import hashlib
import platform
import shutil
import subprocess
import tarfile
from pathlib import Path

REVISION = "5caf076eec200262583f642c01ea316ef48cbd24"
ARCHIVE_SHA256 = "022b98116e66133a395526c23d78623b3d7d769c4883d1d68595380758b38d7c"
VERSION = "3.1.1"
ROOT = Path(__file__).resolve().parent.parent
BUILD = ROOT / "build" / "dds"
DESTINATION = ROOT / "third-party" / "dds"


def run(*args: str) -> None:
    subprocess.run(args, check=True)


def main() -> None:
    if platform.system() != "Linux":
        raise SystemExit("This recipe builds Linux DDS jars; use upstream Bazel for other operating systems.")
    architecture = {"x86_64": "x86_64", "aarch64": "aarch64"}.get(platform.machine())
    if architecture is None:
        raise SystemExit("Unsupported native architecture: " + platform.machine())
    for command in ("curl", "g++", "javac", "jar"):
        if shutil.which(command) is None:
            raise SystemExit("Required build tool is missing: " + command)
    BUILD.mkdir(parents=True, exist_ok=True)
    DESTINATION.mkdir(parents=True, exist_ok=True)
    archive = BUILD / "source.tar.gz"
    if not archive.exists() or hashlib.sha256(archive.read_bytes()).hexdigest() != ARCHIVE_SHA256:
        run("curl", "--fail", "--location", "--retry", "2", "--connect-timeout", "15", "--max-time", "120",
            "https://codeload.github.com/dds-bridge/dds/tar.gz/" + REVISION, "--output", str(archive))
    if hashlib.sha256(archive.read_bytes()).hexdigest() != ARCHIVE_SHA256:
        raise SystemExit("DDS archive checksum mismatch")
    with tarfile.open(archive) as source:
        source.extractall(BUILD / "unpacked", filter="data")
    source = BUILD / "unpacked" / ("dds-" + REVISION)
    staging = BUILD / "jar"
    if staging.exists():
        shutil.rmtree(staging)
    native = staging / "native" / ("linux-" + architecture)
    native.mkdir(parents=True)
    library = native / "libdds.so"
    sources = sorted((source / "library" / "src").rglob("*.cpp"))
    run("g++", "-std=c++20", "-O3", "-DNDEBUG", "-fPIC", "-shared", "-pthread",
        "-static-libstdc++", "-static-libgcc", "-I" + str(source / "library" / "src"),
        *(str(path) for path in sources), "-Wl,--version-script=" + str(source / "jni" / "version_script.lds"),
        "-o", str(library))
    run("javac", "--release", "22", "-d", str(staging),
        *(str(source / "jni" / "java" / "org" / "dds" / "ffm" / name) for name in ("Dds.java", "DdsStatus.java")))
    metadata = staging / "META-INF"
    metadata.mkdir(exist_ok=True)
    shutil.copyfile(source / "LICENSE", metadata / "DDS-LICENSE.txt")
    shutil.copyfile(source / "LICENSE", DESTINATION / "LICENSE")
    (metadata / "DDS-REVISION").write_text(REVISION + "\n", encoding="utf-8")
    run("jar", "--create", "--file", str(DESTINATION / ("dds-ffm-" + VERSION + ".jar")),
        "-C", str(staging), ".")


if __name__ == "__main__":
    main()
