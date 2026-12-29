"""One retry for an isolated hosted Mac allocation failure on master or a current PR."""

import json
import os
import re
import subprocess
import time

MAC_JOBS = {"Native Tests (Apple)", "Desktop DMG Smoke (macOS)"}
ACQUISITION = "The job was not acquired by Runner of type hosted even after multiple attempts"
CAPACITY = "Due to capacity constraints, jobs targeting macOS arm64 runners may experience longer queue times."


def get(path):
    return json.loads(subprocess.check_output(["gh", "api", path]))


def current_pr(repo, run, jobs):
    sha = run["head_sha"]
    pulls = run.get("pull_requests") or []
    if (len(pulls) != 1 or not re.fullmatch(r"[a-f0-9]{40}", sha)
            or run["head_repository"]["id"] != run["repository"]["id"]
            or run["head_repository"]["full_name"] != run["repository"]["full_name"]
            or repo != "repos/" + run["repository"]["full_name"]):
        return False

    if any(j["run_id"] != run["id"] or j["run_attempt"] != 1 or j["head_sha"] != sha
           or j["status"] != "completed" for j in jobs):
        return False
    gate = next(j for j in jobs if j["name"] == "CI Gate")
    failed_steps = [s["name"] for s in gate["steps"] if s["conclusion"] not in ("success", "skipped")]
    if failed_steps != ["Require the expected CI jobs to succeed"]:
        return False

    # A second CI run for the same commit must never start a fresh retry budget.
    history = get(f"{repo}/actions/workflows/ci.yml/runs?event=pull_request&head_sha={sha}&per_page=2")
    if history["total_count"] != 1 or len(history["workflow_runs"]) != 1:
        return False
    only = history["workflow_runs"][0]
    if (only["id"] != run["id"] or only["run_attempt"] != 1 or only["status"] != "completed"
            or only["conclusion"] != "failure"):
        return False

    pr = get(f"{repo}/pulls/{int(pulls[0]['number'])}")
    if not (
        (pr.get("user") or {}).get("type") == "User"
        and not run["head_branch"].lower().startswith("dependabot/")
        and pr["state"] == "open" and not pr["draft"] and pr["base"]["ref"] == "master"
        and pr["base"]["repo"]["id"] == pr["head"]["repo"]["id"] == run["repository"]["id"]
        and pr["head"]["ref"] == run["head_branch"] and pr["head"]["sha"] == sha
    ):
        return False
    # Strict branch protection would require fresh CI after updating an outdated branch.
    return get(f"{repo}/compare/master...{sha}?per_page=1")["status"] == "ahead"


def eligible_job(repo, run_id, sha):
    run = get(f"{repo}/actions/runs/{run_id}")
    if not (
        run["id"] == run_id and run["head_sha"] == sha
        and run["event"] in {"push", "pull_request"}
        and run["path"] == ".github/workflows/ci.yml"
        and run["status"] == "completed" and run["conclusion"] == "failure"
        and run["run_attempt"] == 1
    ):
        return None

    page = get(f"{repo}/actions/runs/{run_id}/attempts/1/jobs?per_page=100")
    jobs = page["jobs"]
    if len(jobs) != page["total_count"] or len({j["name"] for j in jobs}) != len(jobs):
        return None
    failures = [j for j in jobs if j["conclusion"] not in ("success", "skipped")]
    candidates = [j for j in failures if j["name"] in MAC_JOBS]
    if len(failures) != 2 or len(candidates) != 1 or not any(
        j["name"] == "CI Gate" and j["conclusion"] == "failure" for j in failures
    ):
        return None
    job = candidates[0]
    if not capacity_miss(repo, job, strict=run["event"] == "pull_request"):
        return None
    if run["event"] == "push":
        if run["head_branch"] != "master" or sha != get(f"{repo}/git/ref/heads/master")["object"]["sha"]:
            return None
    elif not current_pr(repo, run, jobs):
        return None
    return job["id"]


def capacity_miss(repo, job, *, strict=False):
    if not (
        job["conclusion"] == "cancelled" and job["labels"] == ["macos-15"]
        and job["runner_id"] == 0 and job["steps"] == []
    ):
        return False
    annotations = get(f"{repo}/check-runs/{job['id']}/annotations")
    messages = {a["message"] for a in annotations}
    expected = {ACQUISITION, CAPACITY}
    if strict:
        return len(annotations) == 2 and messages == expected
    return expected <= messages


def retry(repo, run_id, sha):
    job_id = eligible_job(repo, run_id, sha)
    if not job_id:
        print("No isolated Mac capacity miss on an eligible revision.")
        return
    time.sleep(300)
    if eligible_job(repo, run_id, sha) != job_id:
        print("Eligibility changed during backoff.")
        return
    subprocess.run(["gh", "api", "--method", "POST", f"{repo}/actions/jobs/{job_id}/rerun"], check=True)
    message = (f"Confirmed Mac capacity miss on run {run_id}, attempt 1. "
               f"Requested one retry of job {job_id} and its dependents.")
    print(message)
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as output:
            print(message, file=output)


if __name__ == "__main__":
    retry("repos/" + os.environ["GITHUB_REPOSITORY"], int(os.environ["SOURCE_RUN_ID"]),
          os.environ["SOURCE_HEAD_SHA"])
