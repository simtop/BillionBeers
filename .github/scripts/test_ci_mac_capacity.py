import unittest
from unittest.mock import patch

import retry_mac_capacity as mac


class MacRetryTest(unittest.TestCase):
    def setUp(self):
        self.run_data = dict(event="push", head_branch="master", head_sha="abc", run_attempt=1,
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
            mac.retry("repo", 42)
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
