"""Report Mac requests separately from execution, including earlier attempts."""

import json
import subprocess
import sys
from datetime import datetime

from retry_mac_capacity import MAC_JOBS, capacity_miss


def timestamp(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def duration(delta):
    if delta is None or delta.total_seconds() < 0:
        return "—"
    minutes, seconds = divmod(int(delta.total_seconds()), 60)
    hours, minutes = divmod(minutes, 60)
    prefix = f"{hours}h " if hours else ""
    return f"{prefix}{minutes}m{seconds:02d}s"


def report(repo, run_id, jobs, attempt):
    print(f"### Mac requests for run {run_id} through attempt {attempt}\n")
    print("| Attempt | Job | Result | Wait | Execution | Recovery |")
    print("|---|---|---|---|---|---|")
    missed = {}
    seen = set()
    for job in sorted(jobs, key=lambda j: j["run_attempt"]):
        name = job["name"]
        if (name not in MAC_JOBS or job["run_attempt"] > attempt
                or job["conclusion"] in (None, "skipped")):
            continue
        created = timestamp(job["created_at"])
        end = timestamp(job["completed_at"])
        start = timestamp(job["started_at"]) if job["started_at"] else None
        # Partial reruns can copy a prior success under a new job ID.
        key = (name, start, end)
        if key in seen or end < created or (start and start < created):
            continue
        seen.add(key)
        execution = recovery = wait = None
        result = job["conclusion"]
        if capacity_miss(f"repos/{repo}", job):
            result = "capacity miss"
            wait = end - created
            missed.setdefault(name, end)
        elif job["runner_id"] and start:
            wait = start - created
            execution = end - start
            if result == "success" and name in missed:
                recovery = end - missed.pop(name)
        else:
            result = f"{result} (assignment unverified)"
        url = f"https://github.com/{repo}/actions/runs/{run_id}/job/{job['id']}"
        print(f"| {job['run_attempt']} | [{name}]({url}) | {result} | {duration(wait)} "
              f"| {duration(execution)} | {duration(recovery)} |")
    if not seen:
        print("\nNo completed Mac requests.")
    else:
        print("\nRecovery runs from the first confirmed miss to the next success on the same lane.")


if __name__ == "__main__":
    repository, source, number = sys.argv[1:]
    path = f"repos/{repository}/actions/runs/{int(source)}/jobs?filter=all&per_page=100"
    pages = json.loads(subprocess.check_output(["gh", "api", "--paginate", "--slurp", path]))
    report(repository, int(source), [job for page in pages for job in page["jobs"]], int(number))
