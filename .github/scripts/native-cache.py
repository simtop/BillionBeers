#!/usr/bin/env python3
"""Identify and stage Kotlin/Native compiler components; never select tests."""

from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess


CACHE_FORMAT = "native-components-v2"


def cache_identity(root: Path, environment: dict, xcode_version: str, home: Path) -> dict:
    architecture = environment.get("RUNNER_ARCH")
    host = {"ARM64": "aarch64", "X64": "x86_64"}.get(architecture)
    if environment.get("RUNNER_OS") != "macOS" or host is None:
        raise ValueError("the component cache supports only macOS runners")
    if not xcode_version.strip() or not environment.get("ImageOS") or not environment.get("ImageVersion"):
        raise ValueError("the exact Xcode and runner image versions are required")
    catalog = (root / "gradle/libs.versions.toml").read_text()
    version = re.search(r'^org-jetbrains-kotlin\s*=\s*"([0-9A-Za-z.+_-]+)"\s*$', catalog, re.MULTILINE)
    if not version:
        raise ValueError("cannot identify the Kotlin compiler version")
    components = ["dependencies", f"kotlin-native-prebuilt-macos-{host}-{version[1]}"]
    # This cache stores downloaded Kotlin/Native components, not Gradle build outputs.
    # Keep project scripts and unrelated catalog versions out of its identity.
    identity = (
        CACHE_FORMAT,
        environment["RUNNER_OS"],
        architecture,
        host,
        environment["ImageOS"],
        environment["ImageVersion"],
        xcode_version.strip(),
        version[1],
        *components,
    )
    digest = hashlib.sha256("\0".join(identity).encode()).hexdigest()
    directory = home / ".konan"
    if "\n" in str(directory) or "\r" in str(directory):
        raise ValueError("invalid compiler cache directory")
    temporary = Path(environment.get("RUNNER_TEMP", ""))
    if not temporary.is_absolute() or "\n" in str(temporary) or "\r" in str(temporary):
        raise ValueError("an absolute runner temporary directory is required")
    staging = temporary / "native-cache-components"
    return {"key": f"{CACHE_FORMAT}-{architecture}-{digest}",
            "paths": "\n".join(str(staging / name) for name in components),
            "kotlin_version": version[1], "components": components,
            "konan_root": directory, "staging_root": staging}


def copy_components(source: Path, destination: Path, components: list) -> None:
    # Cache actions archive parent directories recursively, so filter the copied files instead
    # of relying on negated globs to remove descendants from the tar archive.
    for name in components:
        directory = source / name
        if not directory.is_dir() or directory.is_symlink():
            raise ValueError("a compiler cache component is missing or is a symlink")
        shutil.copytree(directory, destination / name, dirs_exist_ok=True, symlinks=True,
                        ignore=shutil.ignore_patterns("*.lock", "*.lck"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--mode", choices=("identify", "snapshot", "restore"), default="identify")
    args = parser.parse_args()
    xcode = subprocess.check_output(["xcodebuild", "-version"], text=True)
    record = cache_identity(args.root.resolve(), os.environ, xcode, Path.home())
    if args.mode == "snapshot":
        staging = record["staging_root"]
        if staging.exists():
            shutil.rmtree(staging)
        copy_components(record["konan_root"], staging, record["components"])
        return
    if args.mode == "restore":
        copy_components(record["staging_root"], record["konan_root"], record["components"])
        return
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        output.write(f"key={record['key']}\n")
        output.write(f"paths<<NATIVE_COMPONENT_PATHS\n{record['paths']}\nNATIVE_COMPONENT_PATHS\n")
    print(f"Kotlin/Native {record['kotlin_version']} components keyed by compiler and host toolchain.")


if __name__ == "__main__":
    main()
