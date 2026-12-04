#!/usr/bin/env python3
# Copyright 2026 Morphe.
# https://github.com/MorpheApp/morphe-patches
#
# See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.

"""Verify and stage the external libass-jni release for Java and MPP packaging."""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import shutil
import tarfile
import urllib.request

VERSION = "0.1.0"
BASE = f"https://github.com/MorpheApp/libass-jni/releases/download/v{VERSION}/"
HASHES = {
    "SHA256SUMS": "62abec3d8937d6220470ec8fdabc4164387cc178b17efc8bba866f9f37635e0b",
    "libass-jni-0.1.0-native.tar.gz": "5ef9783304fcf10f1acba4130f1ec9b7c0d2cf1b3c38828a47b234c14dbbbe7b",
}
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read(archive, name):
    member = archive.getmember(name)
    if not member.isfile() or member.size > 64 * 1024 * 1024:
        raise ValueError(f"Invalid release entry: {name}")
    return archive.extractfile(member).read()


def stage(cache, output):
    for name, expected in HASHES.items():
        path = cache / name
        if digest(path.read_bytes()) != expected:
            raise ValueError(f"Release checksum mismatch: {name}")
    sums = dict((name, sha) for sha, name in
                (line.split() for line in (cache / "SHA256SUMS").read_text().splitlines()))
    for name, sha in HASHES.items():
        if name != "SHA256SUMS" and sums.get(name) != sha:
            raise ValueError(f"SHA256SUMS mismatch: {name}")
    with tarfile.open(cache / f"libass-jni-{VERSION}-native.tar.gz") as native:
        for member in native:
            path = PurePosixPath(member.name)
            if path.is_absolute() or ".." in path.parts or not (member.isfile() or member.isdir()):
                raise ValueError(f"Unsafe release entry: {member.name}")
        release = json.loads(read(native, "release.json"))
        if release["version"] != VERSION:
            raise ValueError("Native release version mismatch")
        for name, sha in release["sha256"].items():
            if digest(read(native, name)) != sha:
                raise ValueError(f"Native payload mismatch: {name}")
        files = {"caption-ass-bridge.jar": read(native, "caption-ass-bridge.jar")}
        notices = []
        for member in native.getmembers():
            name = member.name
            if member.isfile() and (name.startswith("licenses/") or name in
                                   ("LICENSE", "LICENSES_THIRD_PARTY.md", "DISTRIBUTION.md")):
                target = name if name.startswith("licenses/") else "licenses/" + name
                files["resources/nekocap-ass/" + target] = read(native, name)
                notices.append(target)
        for abi in ABIS:
            for lib in ("libass.so", "libcaption_ass_bridge.so"):
                name = f"lib/{abi}/{lib}"
                files["resources/nekocap-ass/" + name] = read(native, name)
        files["resources/nekocap-ass/licenses/manifest.txt"] = ("\n".join(sorted(notices)) + "\n").encode()
        if output.exists():
            shutil.rmtree(output)
        for name, data in files.items():
            path = output / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cache", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    for name in HASHES:
        path = args.cache / name
        if not path.exists():
            temporary = path.with_suffix(path.suffix + ".part")
            with urllib.request.urlopen(BASE + name, timeout=60) as response, temporary.open("wb") as destination:
                shutil.copyfileobj(response, destination)
            temporary.replace(path)
    stage(args.cache, args.out)


if __name__ == "__main__":
    main()
