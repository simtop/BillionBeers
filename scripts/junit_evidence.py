"""Validate per-owner JUnit evidence using only the Python standard library."""
import argparse
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


def _count(suite, key, fallback):
    number = int(suite.get(key, fallback))
    if number < 0:
        raise ValueError(f"negative {key}")
    return number


def _suite(suite, cases_only):
    cases = suite.findall("testcase")
    ran = set()
    skipped = failures = errors = 0
    for case in cases:
        failures += case.find("failure") is not None
        errors += case.find("error") is not None
        if case.find("skipped") is not None:
            skipped += 1
        else:
            ran.add(f"{case.get('classname', '')}.{case.get('name', '')}")
    tests = _count(suite, "tests", len(cases))
    declared_skips = _count(suite, "skipped", skipped)
    if declared_skips > tests:
        raise ValueError("skipped exceeds tests")
    # Never let optimistic counters hide failure elements or skipped cases.
    failures = max(failures, _count(suite, "failures", 0))
    errors = max(errors, _count(suite, "errors", 0))
    if cases_only:
        tests = len(cases)
    if cases and (tests < len(cases) or declared_skips != skipped):
        raise ValueError("suite counters disagree with reported cases")
    return tests, skipped if cases_only else declared_skips, failures, errors, ran


def _owner(root, spec, claimed):
    name = spec["name"]
    pattern = spec["reports"]
    required = set(spec.get("required", []))
    tests = skipped = failures = errors = files = 0
    problems = []
    try:
        paths = sorted(root.glob(pattern))
    except (ValueError, OSError) as exc:
        raise ValueError(f"{name}: invalid report pattern {pattern}: {exc}") from exc
    for path in paths:
        if not path.is_file() or path.resolve() != path:
            problems.append(f"expected regular report without links: {path}")
            continue
        if path in claimed:
            problems.append(f"{path} already used by {claimed[path]}")
            continue
        claimed[path] = name
        files += 1
        try:
            document = ET.parse(path).getroot()
            suites = [document] if document.tag == "testsuite" else document.findall("testsuite")
            if document.tag not in {"testsuite", "testsuites"} or not suites:
                raise ValueError("expected testsuite or testsuites with direct suites")
            for suite in suites:
                if suite.find("testsuite") is not None:
                    raise ValueError("nested suite counters are ambiguous")
                total, ignored, failed, broken, ran = _suite(suite, spec.get("cases_only", False))
                tests += total
                skipped += ignored
                failures += failed
                errors += broken
                required.difference_update(ran)
        except (ET.ParseError, OSError, ValueError, LookupError) as error:
            problems.append(f"malformed XML or counters in {path}: {error}")

    executed = tests - skipped
    if not files:
        problems.append(f"no JUnit reports at {root / pattern}")
    elif executed <= 0:
        problems.append(f"no executed tests (zero executed, tests={tests}, skipped={skipped})")
    elif skipped and spec["skips"] == "reject":
        problems.append(f"reports contain skipped tests={skipped}")
    if failures or errors:
        problems.append(f"reports contain failures={failures}, errors={errors}")
    for method in sorted(required):
        problems.append(f"required test did not execute: {method}")
    return dict(name=name, reports=files, tests=tests, skipped=skipped, executed=executed,
                failures=failures, errors=errors, problems=[f"{name}: {p}" for p in problems])


def evaluate(root, owners):
    """Return one summary per scheduled owner. Invalid requests raise ValueError."""
    if not isinstance(owners, list) or not owners:
        raise ValueError("expected a nonempty owners list")
    names = set()
    for spec in owners:
        if not isinstance(spec, dict) or spec.keys() - {"name", "reports", "skips", "required", "cases_only"}:
            raise ValueError(f"invalid owner specification: {spec}")
        name = spec.get("name")
        if not isinstance(name, str) or not name.strip() or name in names:
            raise ValueError(f"invalid or duplicate owner: {name}")
        names.add(name)
        pattern = spec.get("reports")
        if (not isinstance(pattern, str) or not pattern.endswith(".xml")
                or Path(pattern).is_absolute() or ".." in Path(pattern).parts or "\\" in pattern):
            raise ValueError(f"{name}: expected relative XML report pattern")
        if spec.get("skips") not in ("allow", "reject") or not isinstance(spec.get("cases_only", False), bool):
            raise ValueError(f"{name}: expected skips allow/reject and optional boolean cases_only")
        required = spec.get("required", [])
        if not isinstance(required, list) or not all(isinstance(m, str) and m.strip() for m in required):
            raise ValueError(f"{name}: expected a list of required methods")
    claimed = {}
    root = Path(root).resolve()
    results = [_owner(root, spec, claimed) for spec in owners]
    problems = [problem for result in results for problem in result["problems"]]
    return dict(ok=not problems, owners=results, problems=problems)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("request", type=Path, help="JSON with root and owners")
    args = parser.parse_args()
    try:
        request = json.loads(args.request.read_text(encoding="utf-8"))
        if (not isinstance(request, dict) or request.keys() != {"root", "owners"}
                or not isinstance(request["root"], str) or not request["root"].strip()):
            raise ValueError("expected root and owners")
        result = evaluate(args.request.parent / request["root"], request["owners"])
    except (ValueError, OSError) as exc:
        result = dict(ok=False, owners=[], problems=[str(exc)])
    print(json.dumps(result, indent=2))
    for problem in result["problems"]:
        print(problem, file=sys.stderr)
    return 0 if result["ok"] else (1 if result["owners"] else 2)


if __name__ == "__main__":
    sys.exit(main())
