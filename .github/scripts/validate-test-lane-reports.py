#!/usr/bin/env python3
"""Fail a successful test lane when it produced no executed JUnit tests."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from junit_evidence import evaluate

REPORT_PATTERNS = {
    "unit": "**/build/test-results/**/*.xml",
    "desktop": "desktop-app/build/test-results/test/*.xml",
    "web": "web-app/build/test-results/wasmJsBrowserTest/*.xml",
    "phone-debug": "build/outputs/androidTest-results/managedDevice/debug/atdApi35/**/*.xml",
    "phone-kmp": "build/outputs/androidTest-results/managedDevice/androidmain/atdApi35/**/*.xml",
    "tablet": "app/build/outputs/androidTest-results/managedDevice/debug/pixelTabletApi35/**/*.xml",
    "managed-device": "**/build/outputs/androidTest-results/managedDevice/**/*.xml",
}


def validate(root: Path, lane: str, require_test: str | None = None) -> list[str]:
    owner = {
        "name": lane,
        "reports": REPORT_PATTERNS[lane],
        "skips": "allow",
        "required": [require_test] if require_test else [],
    }
    return evaluate(root, [owner])["problems"]


def validate_units(root: Path, sources: Path, graph: dict, jvm_modules: list[str]) -> list[str]:
    """Mirror make test. The separate convention build always runs, Konsist runs later."""
    directories = {node["path"]: node["relativeDirectory"] for node in graph["nodes"]}
    source_sets = {
        "test": ("test",),
        "testDebugUnitTest": ("test", "testDebug"),
        "jvmTest": ("commonTest", "jvmTest"),
        "testAndroidHostTest": ("commonTest", "androidHostTest"),
        "wasmJsBrowserTest": ("commonTest", "wasmJsTest"),
    }
    owners = {}
    tasks = graph["verificationTasks"]["unit"]
    for module in jvm_modules:
        if f"{module}:test" not in tasks:
            return [f"{module}: missing scheduled JVM task"]
    for task in tasks:
        module, name = task.rsplit(":", 1)
        if name == "test" and module not in jvm_modules:
            continue
        directory = directories[module]
        # Source-free configurations and generated Paparazzi-only runners owe no unit XML.
        if any(path.is_file() and path.suffix in {".kt", ".java"}
               for folder in source_sets[name]
               for path in (sources / directory / "src" / folder).rglob("*")):
            owners[task] = directory
    if not owners:
        return ["unit: no main-build test owners discovered"]
    for plugin in ("convention", "foundation", "foundation-kmp"):
        owners[f":build-logic:{plugin}:test"] = f"build-logic/{plugin}"
    selected = []
    for task, directory in owners.items():
        name = task.rsplit(":", 1)[1]
        selected.append({
            "name": task,
            "reports": f"{directory}/build/test-results/{name}/*.xml",
            "skips": "allow",
        })
    return evaluate(root, selected)["problems"]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("lane", choices=REPORT_PATTERNS)
    parser.add_argument("root", nargs="?", type=Path, default=Path.cwd())
    parser.add_argument("--require-test", help="Require this JUnit classname.method to execute")
    parser.add_argument("--unit-graph", type=Path)
    parser.add_argument("--jvm-modules", nargs="+")
    args = parser.parse_args()

    if args.unit_graph:
        if args.lane != "unit" or not args.jvm_modules:
            parser.error("--unit-graph requires the unit lane and --jvm-modules")
        errors = validate_units(args.root, Path.cwd(), json.loads(args.unit_graph.read_text()), args.jvm_modules)
    else:
        errors = validate(args.root, args.lane, args.require_test)
    if errors:
        for error in errors:
            print(f"::error::{error}", file=sys.stderr)
        return 1
    print(f"{args.lane} JUnit reports contain executed tests")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
