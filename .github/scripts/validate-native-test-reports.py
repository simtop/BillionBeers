#!/usr/bin/env python3
"""Validate that every required Apple simulator test module produced real JUnit evidence."""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from junit_evidence import evaluate

REQUIRED_MODULES = ("core-common", "beer-network", "beer-database", "ios-shared")
REPORT_GLOB = "build/test-results/iosSimulatorArm64Test/*.xml"


def validate(root: Path) -> list[str]:
    modules = set(REQUIRED_MODULES)
    for current, directories, _ in os.walk(root):
        directories[:] = [
            name
            for name in directories
            if not name.startswith(".") and name not in {"bin", "build", "node_modules", "rod"}
        ]
        source_root = Path(current)
        if source_root.name != "src":
            continue
        source_sets = ("commonTest", "iosTest", "iosSimulatorArm64Test")
        if any(any((source_root / name).rglob("*.kt")) for name in source_sets if name in directories):
            modules.add(source_root.parent.relative_to(root).as_posix())

    owners = [
        {"name": module, "reports": f"{module}/{REPORT_GLOB}", "skips": "reject"}
        for module in sorted(modules)
    ]
    return evaluate(root, owners)["problems"]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("root", nargs="?", type=Path, default=Path.cwd())
    args = parser.parse_args()
    errors = validate(args.root)
    if errors:
        for error in errors:
            print(f"::error::{error}", file=sys.stderr)
        return 1
    print("Native simulator test reports validated")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
