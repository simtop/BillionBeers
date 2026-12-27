"""Read-only, local evidence from BillionBeers CI. No reruns or workflow dispatches."""

import argparse
import json
import math
import re
import subprocess
from collections import Counter
from statistics import median

from report_mac_timing import MAC_JOBS, capacity_miss, timestamp
from retry_mac_capacity import get

ROLLOUT = "2026-12-26T17:03:25Z"
NATIVE = "Native Tests (Apple)"
FULL = {NATIVE, "Unit Tests", "Screenshot Tests (Paparazzi)",
        "Instrumented Tests (Gradle Managed Device)", "Web Tests (Wasm/static)"}


def pages(path, key):
    raw = subprocess.check_output(["gh", "api", "--paginate", "--slurp", path])
    data = json.loads(raw)
    rows = [row for page in data for row in page[key]]
    if len(rows) != data[0]["total_count"] or len({row["id"] for row in rows}) != len(rows):
        raise SystemExit("Incomplete or changing GitHub results. Narrow the date range or try again.")
    return rows


def lint_restore(log):
    # Gradle restores several archives concurrently. Only the final summary pairs
    # bytes and duration unambiguously with the dependency key.
    match = re.search(r"Requested Key : gradle-dependencies-v2-.*\n"
                      r".*Restored  Key : gradle-dependencies-v2-.*\n"
                      r".*Size: .*\((\d+) B\).*\n.*Time: (\d+) ms", log)
    if match:
        return int(match[1]) / 1048576, int(match[2]) / 1000
    if re.search(r"Did not restore dependencies with key gradle-dependencies-v2-", log):
        return "miss"
    return "unknown"


def lint_sample(repo, job):
    try:
        log = subprocess.check_output(["gh", "api", f"{repo}/actions/jobs/{job['id']}/logs"])
    except subprocess.CalledProcessError:
        return "unknown"
    return lint_restore(log.decode(errors="replace"))


def pr_number(repo, run):
    pulls = run["pull_requests"] or get(f"{repo}/commits/{run['head_sha']}/pulls")
    return pulls[0]["number"] if len(pulls) == 1 else None


def rate(hits, misses):
    total = hits + misses
    return f"{hits}/{total} ({hits / total:.1%})" if total else "0/0"


def timing(values):
    if not values:
        return "no samples"
    p90 = sorted(values)[math.ceil(len(values) * .9) - 1]
    return f"n={len(values)}, median {median(values):g}s, p90 {p90:g}s"


def mac_window(repo, requests):
    window = sorted(requests, key=lambda j: (j["created_at"], j["id"]))[:20]
    misses, waits, executions = [], [], []
    for job in window:
        created = timestamp(job["created_at"])
        end = timestamp(job["completed_at"])
        if capacity_miss(repo, job):
            misses.append(job)
        elif job["runner_id"] and job["started_at"]:
            start = timestamp(job["started_at"])
            waits.append((start - created).total_seconds())
            executions.append((end - start).total_seconds())
    unknown = len(window) - len(waits) - len(misses)
    print(f"ADR 0020: {len(window)}/20 first Mac requests, confirmed misses {len(misses)}, "
          f"{unknown} unverified")
    for job in misses:
        print(f"  {job['created_at']} {job['name']} job {job['id']}")
    if len(misses) > 1:
        print("ADR threshold crossed. Contact GitHub Support and request a two-worker quote.")
    print("Assigned Mac wait:", timing(waits))
    print("Assigned Mac execution:", timing(executions))


def report(repo, samples, since=None):
    gates, native = Counter(), Counter()
    full, requests, lint = {}, [], []
    desktop = set()
    for run, jobs in sorted(samples, key=lambda pair: pair[0]["id"]):
        first = {j["name"]: j for j in jobs if j["run_attempt"] == 1}
        seen = set()
        for job in sorted(jobs, key=lambda j: (j["run_attempt"], j["id"])):
            name = job["name"]
            if (name not in MAC_JOBS or name in seen or job["conclusion"] in (None, "skipped")
                    or job["completed_at"] < job["created_at"]
                    or (job["started_at"] and job["started_at"] < job["created_at"])):
                continue
            seen.add(name)
            if job["created_at"] >= ROLLOUT:
                requests.append(job)
        if run["event"] != "pull_request" or (since and timestamp(run["created_at"]) < since):
            continue
        gate = first.get("CI Gate")
        gates[gate["conclusion"] if gate else "missing"] += 1
        passed = {name for name, j in first.items() if j["conclusion"] == "success"}
        if FULL | {"CI Gate"} <= passed:
            number = pr_number(repo, run)
            if number is None:
                print(f"Excluded ambiguous PR for run {run['id']} from gate timings")
            else:
                seconds = (timestamp(gate["completed_at"]) - timestamp(run["created_at"])).total_seconds()
                if number not in full and "Desktop DMG Smoke (macOS)" in passed:
                    desktop.add(number)
                full.setdefault(number, seconds)
        if "Android Lint" in first and first["Android Lint"]["conclusion"] != "skipped":
            lint.append(lint_sample(repo, first["Android Lint"]))
        if NATIVE in first and first[NATIVE]["runner_id"]:
            steps = {s["name"] for s in first[NATIVE]["steps"] if s["conclusion"] == "success"}
            if any(s.startswith("Applied Native cache ") for s in steps):
                native["applied"] += 1
            elif "No Native cache applied" in steps:
                native["not applied"] += 1
            else:
                native["unknown"] += 1

    print(f"PR first gates: {gates['success']}/{sum(gates.values())} green, {dict(gates)}")
    print(f"Distinct green full PRs ({len(full)}):", timing(list(full.values())))
    print(f"  including {len(desktop)} with Desktop packaging")
    print("PR Native components:", rate(native["applied"], native["not applied"]),
          f"applied, {native['unknown']} unknown")
    hits = [v for v in lint if isinstance(v, tuple)]
    print(f"PR Android Lint: {rate(len(hits), lint.count('miss'))} hits, "
          f"{lint.count('unknown')} unknown")
    if hits:
        print(f"Median dependency archive {median(v[0] for v in hits):.1f} MiB, "
              f"restore {median(v[1] for v in hits):.3f}s")
    mac_window(repo, requests)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--since", default=ROLLOUT, help="UTC start for PR metrics (ISO 8601)")
    args = parser.parse_args()
    since = timestamp(args.since)
    if since.tzinfo is None:
        parser.error("Use a timestamp with timezone")
    repo = "repos/" + subprocess.check_output(
        ["gh", "repo", "view", "--json", "nameWithOwner", "--jq", ".nameWithOwner"], text=True
    ).strip()
    rollout = timestamp(ROLLOUT)
    earliest = min(since, rollout)
    start = earliest.astimezone(rollout.tzinfo).date().isoformat()
    runs = pages(f"{repo}/actions/workflows/ci.yml/runs?created=>={start}&per_page=100", "workflow_runs")
    samples = []
    for run in runs:
        if timestamp(run["created_at"]) < earliest:
            continue
        if run["status"] != "completed":
            print(f"Pending run {run['id']}, results provisional")
            continue
        jobs = pages(f"{repo}/actions/runs/{run['id']}/jobs?filter=all&per_page=100", "jobs")
        samples.append((run, jobs))
    print(f"PR metrics since {args.since}. Mac window starts {ROLLOUT}.")
    report(repo, samples, since)
