import io
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

import ci_reliability as ci


def job(name, **changes):
    return dict(dict(name=name, id=1, run_attempt=1, runner_id=9, conclusion="success",
                     created_at=ci.ROLLOUT, started_at="2026-12-26T17:04:25Z",
                     completed_at="2026-12-26T17:05:25Z", steps=[]), **changes)


def sample(number, jobs, event="pull_request"):
    return dict(id=number, event=event, created_at=ci.ROLLOUT, pull_requests=[{"number": 123}]), jobs


class ReliabilityTest(unittest.TestCase):
    def render(self, samples, since=None):
        with redirect_stdout(io.StringIO()) as output:
            ci.report("repos/a/b", samples, since)
        return output.getvalue()

    def test_retry_cannot_turn_first_gate_green_or_add_a_mac_request(self):
        jobs = [job("CI Gate", conclusion="failure"), job("CI Gate", run_attempt=2),
                job(ci.NATIVE, runner_id=0, conclusion="cancelled"), job(ci.NATIVE, run_attempt=2)]
        with patch.object(ci, "capacity_miss", return_value=True):
            text = self.render([sample(1, jobs)])
        self.assertIn("0/1 green", text)
        self.assertIn("1/20 first Mac requests, confirmed misses 1", text)
        self.assertIn("Assigned Mac wait: no samples", text)

    def test_distinct_first_full_success_and_separate_mac_window(self):
        jobs = [job(name) for name in ci.FULL | {"CI Gate", "Android Lint", "Desktop DMG Smoke (macOS)"}]
        samples = [sample(1, jobs), sample(2, jobs), sample(3, [job("CI Gate")]),
                   sample(4, jobs, "push")]
        with patch.object(ci, "lint_sample", return_value=(600, 9)):
            text = self.render(samples)
        self.assertIn("3/3 green", text)
        self.assertIn("Distinct green full PRs (1): n=1, median 120s", text)
        self.assertIn("2/2 (100.0%) hits", text)
        self.assertIn("including 1 with Desktop packaging", text)
        later = self.render(samples, ci.timestamp("2026-12-27T00:00:00Z"))
        self.assertIn("0/0 green", later)
        self.assertIn("6/20 first Mac requests", later)

    def test_window_freezes_by_creation_then_id_and_ignores_skips_and_copies(self):
        jobs = [job(ci.NATIVE, id=i, runner_id=0, conclusion="cancelled") for i in range(21)]
        samples = [sample(j["id"], [j], "push") for j in reversed(jobs)]
        samples.append(sample(22, [job(ci.NATIVE, conclusion="skipped"),
                                   job(ci.NATIVE, run_attempt=2, created_at="2026-12-26T17:05:00Z")]))
        with patch.object(ci, "capacity_miss", side_effect=lambda _, j: j["id"] in (0, 20)):
            text = self.render(samples)
            self.assertIn("20/20 first Mac requests, confirmed misses 1, 19 unverified", text)
            self.assertNotIn("threshold crossed", text)
            self.assertIn("0/20 first Mac requests", self.render(samples[-1:]))
        with patch.object(ci, "capacity_miss", return_value=True):
            self.assertIn("threshold crossed", self.render(samples[:2]))

    def test_archive_summary_excludes_other_archives_and_unknown_logs(self):
        log = """Cache Size: ~900 MB (943718400 B)
Requested Key : gradle-dependencies-v2-abc
Restored  Key : gradle-dependencies-v2-abc
Size: 1 MB (1048576 B)
Time: 1234 ms"""
        self.assertEqual((1, 1.234), ci.lint_restore(log))
        self.assertEqual("miss", ci.lint_restore("Did not restore dependencies with key gradle-dependencies-v2-a"))
        self.assertEqual("unknown", ci.lint_restore("truncated"))

    def test_merged_pr_fallback_requires_one_match(self):
        run = dict(pull_requests=[], head_sha="abc")
        with patch.object(ci, "get", return_value=[{"number": 9}]):
            self.assertEqual(9, ci.pr_number("repos/a/b", run))
        with patch.object(ci, "get", return_value=[{"number": 9}, {"number": 10}]):
            self.assertIsNone(ci.pr_number("repos/a/b", run))

    def test_missing_page_fails_instead_of_reporting_partial_window(self):
        with patch.object(ci.subprocess, "check_output", return_value=b'[{"total_count":1,"jobs":[]}]'):
            with self.assertRaises(SystemExit):
                ci.pages("path", "jobs")
