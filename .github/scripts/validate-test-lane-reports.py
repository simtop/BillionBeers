#!/usr/bin/env python3
"""Fail a successful test lane when it produced no executed JUnit tests."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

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
    return validate_reports(sorted(root.glob(REPORT_PATTERNS[lane])), lane, require_test)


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
    owners = {":build-logic:convention:test": "build-logic/convention"}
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
    if len(owners) == 1:
        return ["unit: no main-build test owners discovered"]
    errors = []
    for task, directory in owners.items():
        reports = root / directory / "build/test-results" / task.rsplit(":", 1)[1]
        errors.extend(validate_reports(sorted(reports.glob("*.xml")), task))
    return errors


def validate_reports(reports: list[Path], lane: str, require_test: str | None = None) -> list[str]:
    if not reports:
        return [f"{lane}: no JUnit reports were produced"]

    tests = skipped = failures = errors_count = 0
    required_test_executed = False
    errors: list[str] = []
    for report in reports:
        try:
            report_root = ET.parse(report).getroot()
        except ET.ParseError as error:
            errors.append(f"{lane}: malformed XML {report}: {error}")
            continue
        suites = [report_root] if report_root.tag == "testsuite" else list(report_root)
        for suite in suites:
            if suite.tag != "testsuite":
                continue
            tests += int(suite.attrib.get("tests", "0"))
            skipped += int(suite.attrib.get("skipped", "0"))
            failures += int(suite.attrib.get("failures", "0"))
            errors_count += int(suite.attrib.get("errors", "0"))
            for case in suite.findall("testcase"):
                test_id = f"{case.attrib.get('classname', '')}.{case.attrib.get('name', '')}"
                if test_id == require_test and case.find("skipped") is None:
                    required_test_executed = True

    executed = tests - skipped
    if executed <= 0:
        errors.append(f"{lane}: reports contain no executed tests (tests={tests}, skipped={skipped})")
    if failures or errors_count:
        errors.append(f"{lane}: reports contain failures={failures}, errors={errors_count}")
    if require_test and not required_test_executed:
        errors.append(f"{lane}: required test did not execute: {require_test}")
    return errors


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
