#!/usr/bin/env python3
"""Compare the executed Paparazzi preview inventory with its reviewed baseline."""

from __future__ import annotations

import argparse
import collections
import json
import os
import re
import shlex
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path


def read_rows(path: Path) -> list[tuple[str, ...]]:
    rows = []
    for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line:
            continue
        fields = line.split("\t")
        if len(fields) > 10:
            raise ValueError(f"{path}:{line_number}: expected 10 TSV fields")
        row = tuple(fields + [""] * (10 - len(fields)))
        rows.append(row)
    return rows


def format_rows(rows: list[tuple[str, ...]]) -> str:
    # Empty trailing columns are implicit in the baseline to avoid Git's trailing-whitespace
    # check rejecting the tabs Paparazzi emits for unused metadata fields.
    return "".join("\t".join(row).rstrip("\t") + "\n" for row in sorted(rows))


PACKAGE = "com.simtop.billionbeers.screenshot"
CATALOG = (f"{PACKAGE}.SimpleScreenshotTest", "simple_text_screenshot")


def generated_test_class(namespace: str) -> str:
    safe_name = namespace.replace(".", "_")
    return (
        f"{PACKAGE}."
        + safe_name[0].upper()
        + safe_name[1:]
        + "ScreenshotTest"
    )


def screenshot_modules(root: Path) -> dict[str, str]:
    modules = {}
    for directory, children, files in os.walk(root):
        children[:] = [d for d in children if d not in {"build", "src"} and not d.startswith(".")]
        if "build.gradle.kts" not in files:
            continue
        build = Path(directory) / "build.gradle.kts"
        source = build.read_text(encoding="utf-8")
        if '"billionbeers.android.screenshot"' not in source:
            continue
        namespace = re.search(r'namespace\s*=\s*"([^"]+)"', source)
        if not namespace:
            raise ValueError(f"missing screenshot namespace in {build}")
        module = ":".join(build.parent.relative_to(root).parts)
        modules[module] = namespace.group(1)
    if "catalog" not in modules:
        raise ValueError("missing handwritten screenshot owner :catalog")
    return modules


def junit_cases(module: Path, started: int) -> list[ET.Element]:
    cases = []
    results = module / "build/test-results/testDebugUnitTest"
    # Gradle shortens long report filenames. Read identities from the XML itself.
    for report in sorted(results.glob("TEST-*.xml")):
        if report.stat().st_mtime_ns <= started:
            raise ValueError(f"stale JUnit report: {report}")
        suite = ET.parse(report).getroot()
        cases.extend(suite.findall("testcase"))
    return cases


def verify_execution(module: Path, expected: list[tuple[str, str]], started: int) -> None:
    if not expected or len(set(expected)) != len(expected):
        raise ValueError(f"{module}: empty or duplicate screenshot IDs")
    observed = collections.Counter()
    for case in junit_cases(module, started):
        identity = (case.attrib["classname"], case.attrib["name"])
        if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
            raise ValueError(f"{module}: screenshot did not pass: {identity}")
        observed[identity] += 1
    wanted = collections.Counter(expected)
    if wanted != observed:
        raise ValueError(
            f"{module}: JUnit screenshot mismatch. Missing {dict(wanted - observed)}, "
            f"unexpected {dict(observed - wanted)}"
        )


def actual_rows(root: Path, inventory: Path, modules: dict[str, str]) -> list[tuple[str, ...]]:
    started = (inventory / ".started").stat().st_mtime_ns
    files = set(inventory.glob("*.tsv"))
    current = []
    for owner, namespace in modules.items():
        module = root.joinpath(*owner.split(":"))
        if owner == "catalog":
            verify_execution(module, [CATALOG], started)
            continue
        path = inventory / (namespace.replace(".", "_") + ".tsv")
        if path not in files or path.stat().st_mtime_ns <= started:
            raise ValueError(f"missing or stale discovery inventory: {path}")
        files.remove(path)
        rows = read_rows(path)
        if any(row[0] != namespace or not row[1] for row in rows):
            raise ValueError(f"{path}: wrong owner or missing screenshot ID")
        runner = generated_test_class(namespace)
        verify_execution(module, [(runner, f"snapshot[{row[1]}]") for row in rows], started)
        current.extend(rows)
    if files:
        raise ValueError(f"unexpected discovery inventory: {sorted(files)}")
    return current


def orphaned_goldens(
    root: Path,
    rows: list[tuple[str, ...]],
    modules: dict[str, str],
) -> list[tuple[str, str]]:
    previews_by_namespace: dict[str, set[str]] = collections.defaultdict(set)
    for row in rows:
        previews_by_namespace[row[0]].add(row[1])

    orphans = []
    for owner, namespace in modules.items():
        images = root.joinpath(*owner.split(":")) / "src/test/snapshots/images"
        previews = previews_by_namespace[namespace]
        generated_prefix = generated_test_class(namespace).replace(f"{PACKAGE}.", f"{PACKAGE}_") + "_snapshot["
        for golden in images.glob("*.png"):
            if not golden.name.startswith(generated_prefix):
                continue
            preview, separator, _ = golden.name[len(generated_prefix) :].partition("]_")
            if not separator or preview not in previews:
                orphans.append((namespace, golden.relative_to(root).as_posix()))
    return sorted(orphans)


def viewport(directory: Path, preview: tuple[str, ...]) -> dict:
    """Compare dp requests with root constraints. Paparazzi can scale the exported PNG."""
    raw = (directory / "viewport.tsv").read_text(encoding="utf-8").strip().split("\t")
    width, height, min_w, max_w, min_h, max_h = map(int, raw[:6])
    scale, font, theme, locale, direction, policy = raw[6:]
    density = float(scale)
    if policy not in {"exact", "preset"} or density <= 0 or min(max_w, max_h) <= 0:
        raise ValueError(f"invalid viewport: {raw}")
    with (directory / "actual.png").open("rb") as image:
        header = image.read(24)
    if len(header) != 24 or not header.startswith(b"\x89PNG\r\n\x1a\n") or header[12:16] != b"IHDR":
        raise ValueError("invalid focused PNG header")
    dimensions = struct.unpack(">II", header[16:24])
    requested = [n if n > 0 else None for n in (width, height)]
    mismatches = [
        axis for axis, dp, px in zip(("width", "height"), requested, (max_w, max_h))
        if dp and abs(dp * density - px) > 0.5
    ]
    match = "preset-only" if not any(requested) else ("mismatch" if mismatches else "matched")
    root_dp = [round(n / density, 2) for n in (max_w, max_h)]
    preset = "PIXEL_TABLET" if preview[6] == "expanded" else "PIXEL_5"
    print(f"Viewport {match}: requested {requested} dp, {policy} ({preset}) root {root_dp} dp, PNG {dimensions} px")
    return {
        "policy": policy, "preset": preset, "sizeCheck": match, "mismatchedAxes": mismatches,
        "requested": {"dp": requested, "theme": preview[2], "fontScale": float(preview[3]),
                      "locale": preview[4], "direction": preview[5], "device": preview[9]},
        "root": {"maxDp": root_dp, "minPx": [min_w, min_h], "maxPx": [max_w, max_h],
                 "density": density, "fontScale": float(font), "locale": locale,
                 "direction": direction, "theme": theme},
        "pngPx": dimensions,
    }


def focus(root: Path, output: Path, owner: str, namespace: str, case: str, baseline: Path) -> int:
    """Verify one reviewed ID. Never issue a module or suite inventory verdict here."""
    if not re.fullmatch(r"[a-zA-Z0-9_]+", case):
        raise ValueError("use an exact CASE from the inventory, without wildcards or brackets")
    module = root.joinpath(*owner.split(":"))
    if owner == "catalog":
        if case != CATALOG[1]:
            raise ValueError(f"unknown catalog case: {case}")
        runner, method = CATALOG
        suffix = ""
    else:
        matches = [row for row in read_rows(baseline) if row[:2] == (namespace, case)]
        if len(matches) != 1:
            raise ValueError(f"expected one reviewed case for :{owner} / {case}, found {len(matches)}")
        runner, method = generated_test_class(namespace), f"snapshot[{case}]"
        suffix = "_" + case.lower()

    filename = runner.replace(f"{PACKAGE}.", f"{PACKAGE}_") + f"_{method}{suffix}.png"
    golden = module / "src/test/snapshots/images" / filename
    before = golden.read_bytes()
    if not before.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError(f"invalid golden, check Git LFS: {golden}")
    output.mkdir(parents=True, exist_ok=True)
    directory = Path(tempfile.mkdtemp(prefix="case-", dir=output)).resolve()
    print(f"Focused screenshot only: {directory}", flush=True)
    (directory / "expected.png").write_bytes(before)
    started = (directory / "expected.png").stat().st_mtime_ns
    command = shlex.split(os.environ.get("GRADLE_RUNNER", "./gradlew")) + [
        f":{owner}:verifyPaparazziDebug", "--tests", runner,
        "-Pbillionbeers.screenshot.incremental=true", "-Pbillionbeers.screenshot.focus=true",
    ]
    start = time.monotonic()
    env = dict(os.environ, BB_FOCUS_CASE=case, BB_FOCUS_OUTPUT=str(directory))
    result = subprocess.run(command, cwd=root, env=env, check=False)
    elapsed = time.monotonic() - start
    if golden.read_bytes() != before:
        raise ValueError("golden changed during focused verification")
    reports = junit_cases(module, started)
    observed = [(c.attrib["classname"], c.attrib["name"]) for c in reports]
    if observed != [(runner, method)] or reports[0].find("skipped") is not None:
        raise ValueError(f"expected one execution of {runner}.{method}, got {observed}")
    if owner != "catalog":
        discovery = directory / (namespace.replace(".", "_") + ".tsv")
        if [row for row in read_rows(discovery) if row[:2] == (namespace, case)] != matches:
            raise ValueError(f"focused case metadata differs from the baseline: {case}")
    actual = directory / "actual.png"
    if not actual.is_file() or actual.stat().st_size == 0:
        raise ValueError("focused test produced no new frame")
    failed = any(reports[0].find(tag) is not None for tag in ("failure", "error"))
    if failed != bool(result.returncode):
        raise ValueError("Gradle and the focused test outcome disagree")
    if failed:
        delta = module / "build/paparazzi/failures/debug" / ("delta-" + filename)
        if delta.stat().st_mtime_ns <= started:
            raise ValueError(f"stale Paparazzi delta: {delta}")
        shutil.copyfile(delta, directory / "diff.png")
    manifest = {
        "scope": "single-case", "run": directory.name, "module": ":" + owner, "case": case,
        "test": runner + "." + method, "passed": not failed, "seconds": round(elapsed, 3),
        "expected": "expected.png", "actual": "actual.png", "diff": "diff.png" if failed else None,
    }
    if owner != "catalog":
        manifest["viewport"] = viewport(directory, matches[0])
    (directory / "result.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Focused case {'failed' if failed else 'passed'}: {directory / 'result.json'}")
    return int(failed)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path, help="directory written by make screenshot-verify")
    parser.add_argument("baseline", type=Path, help="reviewed TSV inventory baseline")
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="repository root used to find Paparazzi goldens",
    )
    parser.add_argument("--update", action="store_true", help="replace the baseline with this inventory")
    parser.add_argument("--module", help="requested Gradle module, e.g. :feature:savedfilters")
    parser.add_argument("--focus", help="verify a single exact ID in the requested module")
    args = parser.parse_args()
    if args.focus is not None and (not args.module or args.update):
        parser.error("--focus requires --module and cannot update the inventory")

    try:
        if not args.root.is_dir():
            raise ValueError(f"repository root does not exist: {args.root}")
        modules = screenshot_modules(args.root)
        if args.module:
            owner = args.module.removeprefix(":")
            if owner not in modules:
                raise ValueError(f"unknown screenshot owner: {args.module}")
            if args.focus is not None:
                return focus(args.root, args.inventory, owner, modules[owner], args.focus, args.baseline)
            modules = {owner: modules[owner]}
        current = actual_rows(args.root, args.inventory, modules)
        expected = read_rows(args.baseline)
        scoped = set(modules.values())
        expected_in_scope = [row for row in expected if not args.module or row[0] in scoped]
        orphans = orphaned_goldens(args.root, current, modules)
        print(f"Verified {len(current) + int('catalog' in modules)} fresh JUnit screenshots")
        if args.update:
            updated = current + [row for row in expected if args.module and row[0] not in scoped]
            args.baseline.parent.mkdir(parents=True, exist_ok=True)
            args.baseline.write_text(format_rows(updated), encoding="utf-8")
            print(f"Updated {args.baseline} with {len(current)} executed preview configurations")
            return 0
    except (OSError, ValueError, ET.ParseError, KeyError) as error:
        print(f"screenshot inventory error: {error}", file=sys.stderr)
        return 2

    if orphans:
        print("Screenshot goldens without an executed preview were found.", file=sys.stderr)
        for namespace, path in orphans:
            print(f"Orphan: {namespace} / {path}", file=sys.stderr)
        print(
            "Remove the stale Paparazzi golden, then rerun `make screenshot-verify`.",
            file=sys.stderr,
        )
        return 1

    expected_counts = collections.Counter(expected_in_scope)
    current_counts = collections.Counter(current)
    missing = expected_counts - current_counts
    added = current_counts - expected_counts
    if not missing and not added:
        print(
            f"Screenshot inventory matches ({len(current)} preview configurations; "
            "no orphaned generated goldens)"
        )
        return 0

    print("Screenshot inventory differs from the reviewed baseline.", file=sys.stderr)
    for label, differences in (("Missing", missing), ("Added", added)):
        for row, count in sorted(differences.items()):
            print(f"{label} x{count}: {row[0]} / {row[1]}", file=sys.stderr)
    print(
        "After reviewing an intentional preview change, run `make screenshot-inventory-record`.",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
