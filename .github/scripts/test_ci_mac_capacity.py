import os
import unittest
from contextlib import ExitStack
from pathlib import Path
from unittest.mock import patch

import retry_mac_capacity as mac


class MacRetryTest(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        stack.enter_context(patch.dict(os.environ, GITHUB_STEP_SUMMARY=""))
        self.run_data = dict(id=42, event="push", head_branch="master", head_sha="abc", run_attempt=1,
                             path=".github/workflows/ci.yml", status="completed", conclusion="failure")
        self.job = dict(name="Native Tests (Apple)", id=10, conclusion="cancelled",
                        labels=["macos-15"], runner_id=0, steps=[])
        self.jobs = [self.job, dict(name="CI Gate", conclusion="failure"),
                     dict(name="Dependency Guard", conclusion="success")]
        self.annotations = [{"message": mac.ACQUISITION}, {"message": mac.CAPACITY}]
        self.head = "abc"

    def get(self, path):
        return {
            "repo/actions/runs/42": self.run_data,
            "repo/git/ref/heads/master": {"object": {"sha": self.head}},
            "repo/actions/runs/42/attempts/1/jobs?per_page=100": {"jobs": self.jobs, "total_count": 3},
            "repo/check-runs/10/annotations": self.annotations,
        }[path]

    def attempt(self, during_wait=None):
        with patch.object(mac, "get", self.get), patch.object(mac.time, "sleep", side_effect=during_wait) as wait, \
                patch.object(mac.subprocess, "run") as post:
            mac.retry("repo", 42, "abc")
        return wait, post

    def test_only_one_specific_job_after_delay(self):
        for name in mac.MAC_JOBS:
            self.job["name"] = name
            wait, post = self.attempt()
            wait.assert_called_once_with(300)
            post.assert_called_once_with(["gh", "api", "--method", "POST", "repo/actions/jobs/10/rerun"], check=True)

    def test_no_retry_for_unrelated_or_ambiguous_failures(self):
        for record, changes in [
            (self.run_data, dict(event="pull_request", run_attempt=2, head_branch="feature",
                                 path="other", status="queued", head_sha="old", conclusion="cancelled")),
            (self.job, dict(name="Unit Tests", runner_id=1, steps=[{"name": "Checkout"}],
                            labels=["ubuntu-latest"], conclusion="failure")),
            (self.jobs[1], dict(conclusion="success")),
            (self.jobs[2], dict(conclusion="failure")),
        ]:
            for field, value in changes.items():
                with self.subTest(field=field, value=value), patch.dict(record, {field: value}):
                    self.attempt()[1].assert_not_called()
        for annotations in (self.annotations[:1], self.annotations[1:], []):
            self.annotations = annotations
            self.attempt()[1].assert_not_called()

    def test_manual_rerun_or_new_commit_during_delay(self):
        self.attempt(lambda _: self.run_data.update(run_attempt=2))[1].assert_not_called()
        self.run_data["run_attempt"] = 1
        self.attempt(lambda _: setattr(self, "head", "new"))[1].assert_not_called()


class PullRequestRetryTest(unittest.TestCase):
    def setUp(self):
        self.sha = "a" * 40
        self.repo = "repos/owner/repo"
        self.run = dict(id=42, event="pull_request", path=".github/workflows/ci.yml",
                        repository=dict(id=5, full_name="owner/repo"),
                        head_repository=dict(id=5, full_name="owner/repo"),
                        head_sha=self.sha, head_branch="feature", pull_requests=[dict(number=9)],
                        run_attempt=1, status="completed", conclusion="failure")
        self.pr = dict(state="open", draft=False, user=dict(type="User"), base=dict(ref="master", repo=dict(id=5)),
                       head=dict(sha=self.sha, ref="feature", repo=dict(id=5)))
        self.history = dict(total_count=1, workflow_runs=[self.run.copy()])
        self.miss = dict(name="Native Tests (Apple)", id=10, conclusion="cancelled",
                         labels=["macos-15"], runner_id=0, steps=[])
        self.other = dict(name="Desktop DMG Smoke (macOS)", id=11, conclusion="success")
        self.step = dict(name="Require the expected CI jobs to succeed", conclusion="failure")
        gate = dict(name="CI Gate", conclusion="failure", steps=[self.step])
        self.jobs = dict(total_count=3, jobs=[self.miss, self.other, gate])
        for job in self.jobs["jobs"]:
            job.update(run_id=42, run_attempt=1, status="completed", head_sha=self.sha)
        self.notes = [dict(message=mac.ACQUISITION), dict(message=mac.CAPACITY)]
        self.comparison = dict(status="ahead")
        self.api = {
            f"compare/master...{self.sha}?per_page=1": self.comparison,
            "actions/runs/42": self.run,
            "actions/runs/42/attempts/1/jobs?per_page=100": self.jobs,
            "check-runs/10/annotations": self.notes,
            "pulls/9": self.pr,
            f"actions/workflows/ci.yml/runs?event=pull_request&head_sha={self.sha}&per_page=2": self.history,
        }
        stack = ExitStack()
        self.addCleanup(stack.close)
        stack.enter_context(patch.dict(os.environ, GITHUB_STEP_SUMMARY=""))
        stack.enter_context(patch.object(mac, "get", lambda path: self.api[path.removeprefix(self.repo + "/")]))
        self.wait = stack.enter_context(patch.object(mac.time, "sleep"))
        self.post = stack.enter_context(patch.object(mac.subprocess, "run"))

    def attempt(self):
        mac.retry(self.repo, 42, self.sha)

    def test_only_missed_job_and_dependents_once_across_duplicate_events(self):
        for name in mac.MAC_JOBS:
            with self.subTest(name=name):
                self.miss["name"] = name
                self.other["name"] = (mac.MAC_JOBS - {name}).pop()
                self.run["run_attempt"] = 1
                self.post.reset_mock()
                self.wait.reset_mock()
                self.post.side_effect = lambda *a, **kw: self.run.update(run_attempt=2)
                self.attempt()
                self.attempt()
                self.wait.assert_called_once_with(300)
                self.post.assert_called_once_with(
                    ["gh", "api", "--method", "POST", f"{self.repo}/actions/jobs/10/rerun"], check=True
                )

    def test_bot_author_or_dependabot_branch_never_wait_even_after_a_human_push(self):
        self.run["actor"] = dict(type="User")
        for author, branch in [
            (dict(type="Bot", login="dependabot[bot]"), "updates/library"),
            (dict(type="Bot", login="other[bot]"), "feature"),
            (dict(type="User"), "dependabot/gradle/one"),
            (dict(type="User"), "Dependabot/github_actions/two"),
            (None, "feature"),
        ]:
            with self.subTest(author=author, branch=branch):
                self.pr["user"] = author
                self.pr["head"]["ref"] = self.run["head_branch"] = branch
                self.attempt()
        self.wait.assert_not_called()
        self.post.assert_not_called()

    def test_missing_ambiguous_stale_or_untrusted_sources_never_wait(self):
        for record, changes in [
            (self.run, dict(id=43, head_sha="b"*40, event="workflow_dispatch", path="other",
                            head_repository={"id": 6, "full_name": "fork/repo"}, run_attempt=2)),
            (self.pr, dict(state="closed", draft=True)),
            (self.pr["head"], dict(repo={"id": 6}, ref="moved", sha="b"*40)),
            (self.pr["base"], dict(repo={"id": 6}, ref="other")),
            (self.comparison, dict(status="diverged")),
            (self.history, dict(total_count=2, workflow_runs=[])),
            (self.history["workflow_runs"][0], dict(id=43, run_attempt=2, status="in_progress")),
            (self.jobs, dict(total_count=4)),
            (self.miss, dict(run_id=43, run_attempt=2, status="in_progress", head_sha="b"*40)),
            (self.step, dict(name="Verify dependency preparation result")),
            (self.other, dict(conclusion="failure")),
        ]:
            for field, value in changes.items():
                with self.subTest(field=field, value=value), patch.dict(record, {field: value}):
                    self.attempt()
        for pulls in ([], [dict(number=9), dict(number=10)]):
            with patch.dict(self.run, pull_requests=pulls):
                self.attempt()
        self.wait.assert_not_called()
        self.post.assert_not_called()

    def test_mixed_failures_or_unknown_annotations_do_not_trigger_recovery(self):
        for other in ("Unit Tests", "Dependency Guard", "Repository Checks", "Static Analysis (Detekt)"):
            with patch.dict(self.other, name=other, conclusion="failure"):
                self.attempt()
        with patch.dict(self.other, **(self.miss | {"name": self.other["name"], "id": 11})):
            self.attempt()
        self.notes.append(dict(message="The image has been retired"))
        self.attempt()
        self.notes.clear()
        self.attempt()
        self.post.assert_not_called()

    def test_revalidate_head_run_job_and_history_after_wait(self):
        for record, key, new in [
            (self.run, "run_attempt", 2), (self.pr, "state", "closed"),
            (self.comparison, "status", "diverged"),
            (self.pr["head"], "sha", "b"*40), (self.history, "total_count", 2),
            (self.miss, "runner_id", 1), (self.other, "conclusion", "failure"),
        ]:
            with self.subTest(key=key), patch.dict(record):
                self.wait.side_effect = lambda _: record.update({key: new})
                self.attempt()
                self.post.assert_not_called()

    def test_trusted_checkout_and_one_shared_pr_backoff_separate_from_master(self):
        workflow = (Path(__file__).parents[1] / "workflows/retry-mac-capacity.yml").read_text()
        self.assertIn("group: mac-capacity-${{ github.repository_id }}-${{ github.event.workflow_run.event "
                      "== 'pull_request' && 'pr' || github.event.workflow_run.head_sha }}", workflow)
        self.assertIn("!startsWith(github.event.workflow_run.head_branch, 'dependabot/')", workflow)
        self.assertNotIn("queue: max", workflow)
        self.assertIn("cancel-in-progress: false", workflow)
        self.assertIn("ref: ${{ github.sha }}", workflow)
        self.assertIn("persist-credentials: false", workflow)
        self.assertIn("github.event.workflow_run.head_repository.id == github.event.repository.id", workflow)
        self.assertIn("github.event.workflow_run.event == 'pull_request'", workflow)
        self.assertNotIn("branches: [master]", workflow)
