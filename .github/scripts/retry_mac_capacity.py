"""One retry for an isolated hosted Mac allocation failure on a master push."""

import json
import os
import subprocess
import time

MAC_JOBS = {"Native Tests (Apple)", "Desktop DMG Smoke (macOS)"}
ACQUISITION = "The job was not acquired by Runner of type hosted even after multiple attempts"
CAPACITY = "Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times."


def get(path):
    return json.loads(subprocess.check_output(["gh", "api", path]))


def eligible_job(repo, run_id):
    run = get(f"{repo}/actions/runs/{run_id}")
    if not (
        run["event"] == "push" and run["head_branch"] == "master"
        and run["path"] == ".github/workflows/ci.yml"
        and run["status"] == "completed" and run["conclusion"] == "failure"
        and run["run_attempt"] == 1
        and run["head_sha"] == get(f"{repo}/git/ref/heads/master")["object"]["sha"]
    ):
        return None

    page = get(f"{repo}/actions/runs/{run_id}/attempts/1/jobs?per_page=100")
    jobs = page["jobs"]
    if len(jobs) != page["total_count"]:
        return None
    failures = [j for j in jobs if j["conclusion"] not in ("success", "skipped")]
    candidates = [j for j in failures if j["name"] in MAC_JOBS]
    if len(failures) != 2 or len(candidates) != 1 or not any(
        j["name"] == "CI Gate" and j["conclusion"] == "failure" for j in failures
    ):
        return None
    job = candidates[0]
    return job["id"] if capacity_miss(repo, job) else None


def capacity_miss(repo, job):
    if not (
        job["conclusion"] == "cancelled" and job["labels"] == ["macos-15"]
        and job["runner_id"] == 0 and job["steps"] == []
    ):
        return False
    annotations = get(f"{repo}/check-runs/{job['id']}/annotations")
    return {ACQUISITION, CAPACITY} <= {a["message"] for a in annotations}


def retry(repo, run_id):
    job_id = eligible_job(repo, run_id)
    if not job_id:
        print("No isolated Mac capacity miss on the current master push.")
        return
    time.sleep(300)
    if eligible_job(repo, run_id) != job_id:
        print("Eligibility changed during backoff.")
        return
    print(f"Retrying unassigned job {job_id} and dependents on run {run_id}.")
    subprocess.run(["gh", "api", "--method", "POST", f"{repo}/actions/jobs/{job_id}/rerun"], check=True)


if __name__ == "__main__":
    retry("repos/" + os.environ["GITHUB_REPOSITORY"], int(os.environ["SOURCE_RUN_ID"]))
