#!/usr/bin/env python3

from __future__ import annotations

import copy
import importlib.util
import io
import stat
import sys
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch

SCRIPT = Path(__file__).with_name("reconcile-ci-report.py")
SPEC = importlib.util.spec_from_file_location("reconcile_ci_report", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = MODULE
SPEC.loader.exec_module(MODULE)


def pr(sha="abc", repository_id=1):
    return {"number": 7, "state": "open", "html_url": "https://github.test/pr/7",
            "head": {"sha": sha, "ref": "feature/test", "repo": {"id": repository_id}},
            "base": {"repo": {"full_name": "owner/repo"}}}


def run(attempt=1, status="in_progress", conclusion=None, sha="abc", number=1):
    return {"id": number, "run_number": number, "run_attempt": attempt, "status": status,
            "conclusion": conclusion, "head_sha": sha, "head_branch": "feature/test",
            "head_repository": {"id": 1, "owner": {"login": "owner"}}, "event": "pull_request",
            "path": ".github/workflows/ci.yml", "pull_requests": [{"number": 7}],
            "html_url": f"https://github.test/run/{number}"}


def job(name="Unit Tests", step="Run Unit Tests", attempt=1, identifier=10, conclusion="failure"):
    return {"id": identifier, "name": name, "run_attempt": attempt, "status": "completed",
            "conclusion": conclusion, "html_url": f"https://github.test/job/{identifier}",
            "started_at": f"2026-09-17T12:0{attempt}:00Z", "completed_at": f"2026-09-17T12:0{attempt}:59Z",
            "steps": [{"name": step, "conclusion": conclusion, "started_at": f"2026-09-17T12:0{attempt}:00Z",
                       "completed_at": f"2026-09-17T12:0{attempt}:58Z"}]}


def artifact(name="unit-test-reports", attempt=1, identifier=100):
    return {"id": identifier, "name": name, "created_at": f"2026-09-17T12:0{attempt}:59Z", "expired": False}


def archive(entries):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w") as result:
        for name, content in entries:
            result.writestr(name, content)
    return output.getvalue()


class FakeApi:
    token = "token"
    repository = "owner/repo"

    def __init__(self, states):
        self.states = states
        self.index = 0
        self.time = 0
        self.downloads = []
        self.on_download = None

    @property
    def state(self):
        return self.states[self.index]

    def get(self, path):
        if path == "pulls/7":
            return copy.deepcopy(self.state.get("pr", pr()))
        if path.startswith("actions/runs/"):
            return copy.deepcopy(self.state["run"])
        raise AssertionError(path)

    def pages(self, path, key=None):
        if path.startswith("actions/workflows/"):
            return copy.deepcopy(self.state.get("runs", [self.state["run"]] if self.state.get("run") else []))
        if "/attempts/" in path:
            if self.state.get("jobs_error"):
                raise OSError("metadata unavailable")
            return copy.deepcopy(self.state.get("jobs", []))
        if "filter=all" in path:
            return copy.deepcopy(self.state.get("history", []))
        if path.endswith("/artifacts"):
            if self.state.get("artifacts_error"):
                raise OSError("artifact API unavailable")
            return copy.deepcopy(self.state.get("artifacts", []))
        raise AssertionError(path)

    def download(self, path, limit):
        self.downloads.append(path)
        content = self.state.get("downloads", {}).get(path, b"")
        if self.on_download:
            callback, self.on_download = self.on_download, None
            callback()
        if isinstance(content, Exception):
            raise content
        return content

    def clock(self):
        return self.time

    def sleep(self, seconds):
        self.time += seconds
        self.index = min(self.index + 1, len(self.states) - 1)


class FakePublisher:
    def __init__(self, initial=None):
        self.body = initial
        self.writes = []
        self.creations = 0

    def __call__(self, token, repository, pr_number, marker, body, *, create, is_current, reset=False):
        if reset and self.body:
            state = next((line for line in body.splitlines() if line.startswith("<!-- billionbeers-ci:state ")), None)
            if state and state in self.body.splitlines():
                return "https://github.test/comment/1"
        if not is_current() or (not create and self.body is None):
            return None
        if self.body is None:
            self.creations += 1
        if self.body != body:
            self.writes.append(body)
        self.body = body
        return "https://github.test/comment/1"


def watch(states, initial=None, budget=20):
    api = FakeApi(states)
    publisher = FakePublisher(initial)
    MODULE.watch(api, 7, budget=budget, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
    return api, publisher


class ReconcileCiReportTest(unittest.TestCase):
    def test_green_dependabot_behind_creates_actionable_diagnosis(self):
        source = pr()
        source["user"] = {"login": "dependabot[bot]"}
        source["mergeable_state"] = "behind"
        _, publisher = watch([{"pr": source, "run": run(status="completed", conclusion="success")}])
        self.assertEqual(1, publisher.creations)
        self.assertIn("Branch is behind master", publisher.body)

    def test_preparation_uses_latest_current_source_and_latest_attempt(self):
        source = pr()
        source["user"] = {"login": "dependabot[bot]"}
        source["head"]["repo"]["full_name"] = "owner/repo"
        latest = run(number=4, attempt=2, status="completed", conclusion="success")
        latest["path"] = ".github/workflows/regen-verification-metadata.yml"
        latest["head_repository"]["full_name"] = "owner/repo"
        latest["display_title"] = "Dependency preparation | mode=write | ref=feature/test"
        latest["status"] = "in_progress"
        latest["conclusion"] = None
        old = dict(latest, id=3, run_number=3, run_attempt=5)
        stale = dict(latest, id=5, run_number=5, head_sha="stale")
        foreign = dict(latest, id=6, run_number=6, head_repository={"full_name": "fork/repo"})
        api = Mock(repository="owner/repo")
        api.pages.return_value = [old, latest, stale, foreign]
        api.get.side_effect = lambda path: dict(latest if path.endswith("/4") else stale)
        api.pages.side_effect = lambda path, key=None, **kwargs: ([{"filename": "gradle/libs.versions.toml"}]
            if path == "pulls/7/files" else [old, latest, stale, foreign])
        selected = MODULE.preparation_current(api, source)
        self.assertEqual(latest["id"], selected["id"])
        self.assertEqual("pending", selected["category"])
        self.assertIn(stale["id"], [item["id"] for item in selected["stale_runs"]])

    def test_preparation_snapshot_classifies_actual_error_and_filters_artifacts(self):
        failed = run(status="completed", conclusion="failure")
        api = Mock()
        api.pages.side_effect = [
            [job(step="Review dependency coordinate changes")],
            [{"id": 1, "name": "dependency-preparation-1-1", "expired": False},
             {"id": 2, "name": "dependency-preparation-1-2", "expired": False},
             {"id": 3, "name": "dependency-preparation-1-1-apple", "expired": False},
             {"id": 4, "name": "dependency-preparation-resources-1-1-web", "expired": False}],
        ]
        api.download.return_value = b"##[error]This bump adds or removes dependency coordinates, not just versions."
        result = MODULE.preparation_snapshot(api, failed)
        self.assertEqual("coordinate_change", result["category"])
        self.assertEqual([1, 3, 4], [item["id"] for item in result["artifacts"]])

    def test_second_verified_shutdown_requires_manual_investigation(self):
        failed = run(attempt=2, status="completed", conclusion="failure")
        lane = job(name="Regenerate verification-metadata.xml (linux)",
                   step="Resolve and record platform lane", attempt=2)
        companion = {"id": 11, "name": "Regenerate verification-metadata.xml (web)",
                     "conclusion": "cancelled", "started_at": None,
                     "steps": [{"name": "Resolve and record platform lane", "conclusion": "skipped",
                                "started_at": None}]}
        api = Mock()
        api.pages.side_effect = lambda path, key=None: ([lane, companion] if "/attempts/" in path else [])
        api.download.return_value = b"##[error]The runner has received a shutdown signal.\n##[error]Process completed with exit code 143.\n"
        result = MODULE.preparation_snapshot(api, failed)
        self.assertEqual("manual_investigation_required", result["category"])
        self.assertEqual("operational_termination", result["cause_category"])

    def test_build_failure_is_not_overwritten_by_manual_shutdown_category(self):
        failed = run(attempt=2, status="completed", conclusion="failure")
        lane = job(name="Regenerate verification-metadata.xml (linux)",
                   step="Resolve and record platform lane", attempt=2)
        api = Mock()
        api.pages.side_effect = lambda path, key=None: ([lane] if "/attempts/" in path else [])
        api.download.return_value = b"> Task :resolve FAILED\n##[error]The runner has received a shutdown signal.\n##[error]Process completed with exit code 143.\n"
        result = MODULE.preparation_snapshot(api, failed)
        self.assertEqual("build_test_or_policy_failure", result["category"])

    def test_verified_shutdown_with_started_cancelled_companion_requires_manual_review(self):
        failed = run(attempt=1, status="completed", conclusion="failure")
        lane = job(name="Regenerate verification-metadata.xml (linux)",
                   step="Resolve and record platform lane")
        companion = job(name="Regenerate verification-metadata.xml (web)",
                        step="Resolve and record platform lane", identifier=11, conclusion="cancelled")
        api = Mock()
        api.pages.side_effect = lambda path, key=None: ([lane, companion] if "/attempts/" in path else [])
        api.download.return_value = b"##[error]The runner has received a shutdown signal.\n##[error]Process completed with exit code 143.\n"
        result = MODULE.preparation_snapshot(api, failed)
        self.assertEqual("manual_investigation_required", result["category"])
        self.assertEqual("operational_termination", result["cause_category"])
        self.assertEqual("ineligible_matrix_failure_set", result["manual_investigation_reason"])

    def setUp(self):
        # Simulated outages must not create real GitHub warning annotations in the test job.
        warnings = patch.object(MODULE, "warning")
        self.warnings = warnings.start()
        self.addCleanup(warnings.stop)

    def test_two_failures_then_rerun_then_success_reuse_one_comment(self):
        unit = job()
        screenshot = job("Screenshot Tests (Paparazzi)", "Verify Screenshot Tests", identifier=20)
        second_screenshot = job("Screenshot Tests (Paparazzi)", "Verify Screenshot Tests", attempt=2, identifier=21)
        _, publisher = watch([
            {"run": run(), "jobs": [unit]},
            {"run": run(), "jobs": [unit, screenshot]},
            {"run": run(attempt=2)},
            {"run": run(attempt=2), "jobs": [second_screenshot]},
            {"run": run(attempt=2, status="completed", conclusion="success")},
        ])
        self.assertEqual(1, publisher.creations)
        self.assertIn("### Unit Tests", publisher.writes[0])
        self.assertNotIn("### Screenshot", publisher.writes[0])
        both = next(body for body in publisher.writes if "### Unit Tests" in body and "### Screenshot" in body)
        self.assertEqual(1, both.count("### Unit Tests"))
        second = [body for body in publisher.writes if '"attempt": 2' in body]
        self.assertTrue(second)
        self.assertTrue(all("### Unit Tests" not in body for body in second))
        self.assertTrue(any("### Screenshot" in body for body in second))
        self.assertIn("CI passed", publisher.body)
        self.assertNotIn("### Screenshot", publisher.body)

    def test_clean_run_never_creates_a_success_or_pending_comment(self):
        _, publisher = watch([{"run": run()}, {"run": run(status="completed", conclusion="success")}])
        self.assertEqual([], publisher.writes)
        self.assertEqual(0, publisher.creations)

    def test_new_commit_clears_old_failures_before_its_run_exists(self):
        _, publisher = watch([
            {"run": run(), "jobs": [job()]},
            {"pr": pr("def"), "run": None},
            {"pr": pr("def"), "run": run(sha="def", number=2, status="completed", conclusion="success")},
        ])
        pending = next(body for body in publisher.writes if "Awaiting CI" in body)
        self.assertNotIn("### Unit Tests", pending)
        self.assertIn('"sha": "def"', pending)
        self.assertIn("CI passed", publisher.body)

    def test_old_same_sha_rerun_cannot_supersede_newer_original_run(self):
        older = run(attempt=9, number=1)
        newer = run(number=2)
        api = FakeApi([{"run": newer, "runs": [older, newer]}])
        _, actual = MODULE.current(api, 7)
        self.assertEqual(2, actual["id"])

    def test_delayed_completion_reconciles_current_run_not_event_snapshot(self):
        api = FakeApi([{"run": run(number=2, status="completed", conclusion="success")}])
        number = MODULE.resolve_pr(api, run(number=1))
        self.assertEqual(7, number)
        publisher = FakePublisher("old failure")
        MODULE.watch(api, number, budget=5, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
        self.assertIn("run/2", publisher.body)
        self.assertIn("CI passed", publisher.body)

    def test_generation_change_during_download_discards_old_failure(self):
        api = FakeApi([
            {"run": run(), "jobs": [job()]},
            {"pr": pr("def"), "run": run(sha="def", number=2, status="completed", conclusion="success")},
        ])
        api.on_download = lambda: setattr(api, "index", 1)
        publisher = FakePublisher("old failure")
        MODULE.watch(api, 7, budget=5, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
        self.assertTrue(all("### Unit Tests" not in body for body in publisher.writes))
        self.assertIn("CI passed", publisher.body)

    def test_partial_rerun_keeps_only_genuinely_unresolved_older_jobs(self):
        old_unit = job()
        old_screen = job("Screenshot Tests (Paparazzi)", "Verify Screenshot Tests", identifier=20)
        new_unit = job(attempt=2, identifier=11, conclusion="success")
        jobs = MODULE.effective_jobs([new_unit], [old_unit, old_screen, new_unit], 2)
        self.assertEqual(2, len(jobs))
        unit = next(item for item in jobs if item["name"] == "Unit Tests")
        self.assertEqual("success", unit["conclusion"])
        self.assertFalse(unit["carried_forward"])
        _, publisher = watch([{"run": run(attempt=2, status="completed", conclusion="failure"),
                              "jobs": [new_unit], "history": [old_unit, old_screen]}])
        self.assertNotIn("### Unit Tests", publisher.body)
        self.assertIn("Unresolved result from attempt 1", publisher.body)
        self.assertNotIn("No failed testcase", publisher.body)

    def test_artifacts_must_belong_to_the_producer_execution(self):
        producer = job(attempt=2)
        self.assertFalse(MODULE.artifact_for_job(artifact(attempt=1), producer))
        self.assertTrue(MODULE.artifact_for_job(artifact(attempt=2), producer))
        self.assertFalse(MODULE.artifact_for_job(dict(artifact(attempt=2), expired=True), producer))
        self.assertFalse(MODULE.artifact_for_job(artifact(attempt=2), dict(producer, carried_forward=True)))
        self.assertFalse(MODULE.artifact_for_job(dict(artifact(), created_at="invalid"), producer))
        self.assertFalse(MODULE.artifact_for_job(artifact(attempt=2), dict(producer, completed_at=None)))

    def test_missing_or_delayed_report_does_not_hide_failure_and_downloads_are_cached(self):
        xml = '<testsuite><testcase classname="Example" name="failed"><failure>expected 1</failure></testcase></testsuite>'
        content = archive([("core/build/test-results/test/TEST-core.xml", xml)])
        states = [
            {"run": run(), "jobs": [job()]},
            {"run": run(), "jobs": [job()], "artifacts": [artifact()],
             "downloads": {"actions/artifacts/100/zip": content}},
            {"run": run(status="completed", conclusion="failure"), "jobs": [job()], "artifacts": [artifact()],
             "downloads": {"actions/artifacts/100/zip": content}},
        ]
        api, publisher = watch(states)
        self.assertIn("### Unit Tests", publisher.writes[0])
        self.assertNotIn("Example#failed", publisher.writes[0])
        self.assertIn("Example#failed", publisher.body)
        self.assertEqual(1, api.downloads.count("actions/artifacts/100/zip"))
        self.assertEqual(1, api.downloads.count("actions/jobs/10/logs"))

    def test_coverage_only_does_not_download_unrelated_reports(self):
        coverage = job(step="Coverage floor check")
        api, publisher = watch([{"run": run(status="completed", conclusion="failure"), "jobs": [coverage],
                                 "artifacts": [artifact(), artifact("unit-coverage-reports", identifier=101)],
                                 "downloads": {"actions/jobs/10/logs": b"2026-09-17T12:01:30Z Line coverage 48.5% is below the floor 52.5%."}}])
        self.assertEqual(["actions/jobs/10/logs"], api.downloads)
        self.assertIn("48.5%", publisher.body)
        self.assertIn("unit-coverage-reports", publisher.body)
        self.assertNotIn("unit-test-reports", publisher.body)

    def test_api_outage_never_fabricates_success_or_old_generation_results(self):
        _, publisher = watch([
            {"run": run(), "jobs": [job()]},
            {"run": run(attempt=2), "jobs_error": True},
        ], budget=3)
        self.assertIn('"attempt": 2', publisher.body)
        self.assertNotIn("### Unit Tests", publisher.body)
        self.assertNotIn("CI passed", publisher.body)

    def test_artifact_api_failure_preserves_known_job_failure(self):
        _, publisher = watch([{"run": run(status="completed", conclusion="failure"), "jobs": [job()], "artifacts_error": True}])
        self.assertIn("### Unit Tests", publisher.body)
        self.assertIn("evidence is incomplete", publisher.body)

    def test_deadline_is_bounded_and_completion_event_can_finish(self):
        api, publisher = watch([{"run": run(), "jobs": [job()]}], budget=2)
        self.assertEqual(2, api.time)
        self.assertIn("Live reporting paused", publisher.body)
        api = FakeApi([{"run": run(status="completed", conclusion="success")}])
        MODULE.watch(api, 7, budget=5, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
        self.assertIn("CI passed", publisher.body)
        self.assertNotIn("Live reporting paused", publisher.body)
        self.assertEqual(1, publisher.creations)

    def test_unchanged_snapshot_skips_comment_lookup_and_publication(self):
        api = FakeApi([{"run": run(), "jobs": [job()]}])
        actual = FakePublisher()
        publisher = Mock(side_effect=actual)
        MODULE.watch(api, 7, budget=4, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
        # Initial update-only reset, first failure, and deadline note; not every poll.
        self.assertEqual(3, publisher.call_count)
        self.assertEqual(1, actual.creations)

    def test_closed_pr_does_not_publish(self):
        _, publisher = watch([{"pr": dict(pr(), state="closed"), "run": run()}], initial="old")
        self.assertEqual([], publisher.writes)

    def test_merged_pr_completion_refreshes_the_final_report(self):
        merged = dict(pr(), state="closed", merged_at="2026-10-14T10:00:00Z")
        completed = run(status="completed", conclusion="success")
        api, publisher = watch([{"pr": merged, "run": completed}], initial="old failure from prior commit")
        self.assertIn("CI passed", publisher.body)
        self.assertNotIn("old failure", publisher.body)
        self.assertEqual(1, api.time)

    def test_merged_pr_is_resolved_from_delayed_completion_event(self):
        merged = dict(pr(), state="closed", merged_at="2026-10-14T10:00:00Z")
        api = Mock(repository="owner/repo")
        api.pages.return_value = [{"number": 7}]
        api.get.return_value = merged
        self.assertEqual(7, MODULE.resolve_pr(api, run(status="completed", conclusion="success")))

    def test_merged_pr_is_not_updated_until_ci_run_completes(self):
        merged = dict(pr(), state="closed", merged_at="2026-10-14T10:00:00Z")
        _, publisher = watch([{"pr": merged, "run": run()}], initial="old failure")
        self.assertEqual([], publisher.writes)

    def test_missing_fork_association_uses_api_and_verifies_source_repository(self):
        api = Mock(repository="owner/repo")
        upstream = run()
        upstream["pull_requests"] = []
        api.pages.return_value = [{"number": 7}, {"number": 8}]
        api.get.side_effect = [pr(), dict(pr(repository_id=999), number=8)]
        self.assertEqual(7, MODULE.resolve_pr(api, upstream))
        api.pages.assert_called_once_with("commits/abc/pulls")

    def test_fork_commit_lookup_failure_falls_back_to_verified_open_pr(self):
        api = Mock(repository="owner/repo")
        upstream = dict(run(), pull_requests=[])
        api.pages.side_effect = [OSError("fork commit unavailable"), [{"number": 7}]]
        api.get.return_value = pr()
        self.assertEqual(7, MODULE.resolve_pr(api, upstream))
        self.assertIn("head=owner%3Afeature%2Ftest", api.pages.call_args.args[0])

    def test_ambiguous_pr_association_or_non_pr_workflow_is_skipped(self):
        api = Mock(repository="owner/repo")
        upstream = run()
        upstream["pull_requests"] = [{"number": 7}, {"number": 8}]
        api.get.side_effect = [pr(), dict(pr(), number=8)]
        self.assertIsNone(MODULE.resolve_pr(api, upstream))
        self.assertIsNone(MODULE.resolve_pr(api, dict(run(), event="push")))

    def test_pagination_reads_all_jobs(self):
        api = MODULE.GitHub("token", "owner/repo")
        with patch.object(api, "get", side_effect=[{"jobs": [{"id": 1}] * 100}, {"jobs": [{"id": 2}]}]) as get:
            self.assertEqual(101, len(api.pages("actions/runs/1/jobs?filter=all", "jobs")))
            self.assertIn("&per_page=100&page=2", get.call_args.args[0])

    def test_repository_lookup_does_not_append_a_trailing_slash(self):
        api = MODULE.GitHub("token", "owner/repo")
        repository = {"default_branch": "master"}
        with patch.object(MODULE.PUBLISH, "api_request", return_value=repository) as request:
            self.assertEqual(repository, api.get(""))
            request.assert_called_once_with("token", "https://api.github.com/repos/owner/repo")

    def test_step_log_does_not_attribute_another_steps_error(self):
        logs = "2026-09-17T12:00:01Z ##[error]wrong step\n2026-09-17T12:01:30Z ##[error]right step\n"
        self.assertEqual("right step", MODULE.RENDER.error_excerpt(MODULE.step_log(logs, job()["steps"][0])))

    def test_fractional_log_timestamp_in_last_step_second_is_included(self):
        log = "2026-09-17T12:01:58.0848565Z ❌ Line coverage 48.5% is below the floor 52.5%."
        self.assertEqual("Line coverage 48.5% is below the floor 52.5%.",
                         MODULE.RENDER.error_excerpt(MODULE.step_log(log, job()["steps"][0])))

    def test_rerun_never_downloads_same_name_old_artifact(self):
        api = FakeApi([{"run": run(attempt=2), "jobs": [job(attempt=2)]}])
        evidence = MODULE.Evidence(api)
        jobs = evidence.enrich(run(attempt=2), [job(attempt=2)], [artifact(attempt=1)])
        self.assertEqual([], jobs[0]["artifacts"])
        self.assertFalse(any("/artifacts/" in path for path in api.downloads))

    def test_evidence_redirect_drops_authorization_and_enforces_size_limit(self):
        api = MODULE.GitHub("secret-token", "owner/repo")
        redirect = MODULE.urllib.error.HTTPError("https://api.github.com", 302, "Found",
                                                {"Location": "https://storage.test/signed"}, None)
        response = Mock()
        response.__enter__ = Mock(return_value=response)
        response.__exit__ = Mock(return_value=False)
        response.read.return_value = b"ok"
        with patch.object(MODULE.urllib.request, "build_opener") as opener, patch.object(MODULE.urllib.request, "urlopen", return_value=response) as fetch:
            opener.return_value.open.side_effect = redirect
            self.assertEqual(b"ok", api.download("actions/jobs/1/logs", 10))
            fetch.assert_called_once_with("https://storage.test/signed", timeout=20)
            response.read.assert_called_once_with(11)
            response.read.return_value = b"x" * 11
            with self.assertRaises(ValueError):
                api.download("actions/jobs/1/logs", 10)

    def test_archive_rejects_traversal_symlinks_and_oversize(self):
        for name in ("../TEST-escape.xml", "/TEST-escape.xml", "..\\TEST-escape.xml"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                MODULE.parse_archive(archive([(name, "data")]), "unit")
        link = zipfile.ZipInfo("TEST-link.xml")
        link.external_attr = (stat.S_IFLNK | 0o777) << 16
        with self.assertRaises(ValueError):
            MODULE.parse_archive(archive([(link, "target")]), "unit")
        with patch.object(MODULE, "MAX_XML", 1), self.assertRaises(ValueError):
            MODULE.parse_archive(archive([("core/build/test-results/test/TEST-a.xml", "123")]), "unit")

    def test_malformed_xml_and_non_report_files_are_not_executed(self):
        report = MODULE.parse_archive(archive([
            ("core/build/test-results/test/TEST-a.xml", "<broken>"),
            ("malicious.py", "raise RuntimeError('must never execute')"),
        ]), "unit")
        self.assertEqual([], report["failures"])
        self.assertEqual(1, len(report["unreadable"]))

    def test_workflow_preserves_trusted_checkout_and_serialized_writer(self):
        root = SCRIPT.parents[2]
        workflow = (root / ".github/workflows/ci-report.yml").read_text()
        self.assertIn("types: [requested, in_progress, completed]", workflow)
        self.assertIn("in_progress", workflow.split("types:", 1)[1].split("permissions:", 1)[0])
        self.assertNotIn("workflow_run.conclusion != 'success'", workflow)
        refs = MODULE.re.findall(r"^\s+ref: (.+)$", workflow, MODULE.re.MULTILINE)
        self.assertEqual(["${{ github.event.repository.default_branch }}"] * 5, refs)
        self.assertEqual(5, workflow.count("persist-credentials: false"))
        self.assertIn("group: ci-diagnosis-${{ github.repository_id }}-${{ needs.resolve.outputs.pr_number }}", workflow)
        self.assertIn("cancel-in-progress: false", workflow)
        self.assertNotIn("issues: write", workflow.split("  comment:")[0])
        ci = (root / ".github/workflows/ci.yml").read_text()
        self.assertIn("run: make ci-report-test", ci)
        screenshots = ci.split("  screenshot-tests:")[1].split("  instrumented-tests:")[0]
        self.assertNotRegex(screenshots, r"(?m)^    continue-on-error:")
        for name, body in MODULE.re.findall(
            r"(?ms)^      - name: ([^\n]+)\n(.*?)(?=^      - name:|\Z)", screenshots
        ):
            if "continue-on-error" in body:
                self.assertIn(name, {"Summarize screenshot task work", "Archive screenshot Gradle profiles"})
        self.assertNotIn("Signal Failure", screenshots)
        # Keep step-aware commands from silently drifting when CI steps are renamed.
        step_names = set(MODULE.re.findall(r"- name: (.+)", ci))
        self.assertEqual(set(), set(MODULE.RENDER.STEP_RULES) - step_names - {"Signal Failure"})

    def test_preparation_guards_use_stable_workflow_path_with_custom_run_title(self):
        root = SCRIPT.parents[2]
        workflow = (root / ".github/workflows/ci-report.yml").read_text()
        preparation = (root / ".github/workflows/regen-verification-metadata.yml").read_text()
        preparation_path = "github.event.workflow_run.path == '.github/workflows/regen-verification-metadata.yml'"
        refresh = workflow.split("  refresh-gate:", 1)[1].split("  resolve:", 1)[0]
        resolve = workflow.split("  resolve:", 1)[1].split("  recovery:", 1)[0]
        recovery = workflow.split("  recovery:", 1)[1].split("  comment:", 1)[0]

        for job in (refresh, resolve, recovery):
            self.assertIn(preparation_path, job)
        self.assertIn("github.event.workflow_run.event == 'pull_request' ||", resolve)
        self.assertIn("github.event.workflow_run.conclusion == 'failure'", recovery)
        self.assertNotIn("workflow_run.name == 'Regenerate Verification Metadata'", workflow)
        self.assertRegex(preparation, r"(?m)^run-name: Dependency preparation \| mode=")
        self.assertIn("workflows: [BillionBeers CI, Regenerate Verification Metadata]", workflow)

    def test_transient_download_error_can_recover(self):
        api = FakeApi([{"run": run(), "downloads": {"actions/jobs/10/logs": OSError("not ready")}},
                       {"run": run(), "downloads": {"actions/jobs/10/logs": b"2026-09-17T12:01:30Z ##[error]real failure"}}])
        evidence = MODULE.Evidence(api)
        first = evidence.enrich(run(), [job()], [])
        self.assertTrue(first[0]["diagnostics"]["Run Unit Tests"]["unavailable"])
        api.index = 1
        second = evidence.enrich(run(), [job()], [])
        self.assertEqual("real failure", second[0]["diagnostics"]["Run Unit Tests"]["error"])

    def test_long_preparation_has_a_bounded_extended_watch(self):
        for prep, seconds in ((None, 900), (run(number=42) | {"category": "pending"}, 2700)):
            api = FakeApi([{"run": run()}])
            with patch.object(MODULE, "preparation_current", return_value=prep):
                MODULE.watch(api, 7, clock=api.clock, sleep=api.sleep, publisher=FakePublisher())
            self.assertEqual(seconds, api.time)

    def test_gate_wait_lifecycle_and_current_lane(self):
        # Sanitized sequence from #513. Tests finish while the Apple writer is active.
        source = run()
        prep = run(number=42) | {"category": "pending"}
        lane = {"name": "Regenerate verification-metadata.xml (apple)", "run_id": 42,
                "run_attempt": 1, "head_sha": "abc", "status": "in_progress"}
        jobs = [job(name=name, conclusion="success") for name in sorted(MODULE.CI_REQUIRED_JOBS - {
            "CI Gate", "Track failed master CI run"})]
        gate = {"name": "CI Gate", "status": "in_progress", "run_attempt": 1, "steps": [
            {"name": "Require the expected CI jobs to succeed", "conclusion": "success"},
            {"name": "Verify dependency preparation result", "status": "in_progress"}]}
        jobs.append(gate)
        pending = {"run": source, "jobs": jobs}
        api = FakeApi([pending, pending, {"run": run(status="completed", conclusion="success")}])
        real_pages = api.pages

        def pages(path, key=None):
            if path == "actions/runs/42/attempts/1/jobs":
                return [lane, lane | {"name": "unknown job"}]
            return real_pages(path, key)

        api.pages = pages
        publisher = FakePublisher()
        with patch.object(MODULE, "preparation_current", side_effect=lambda *args: prep if api.index < 2 else None):
            MODULE.watch(api, 7, budget=6, interval=1, clock=api.clock, sleep=api.sleep, publisher=publisher)
        self.assertEqual(1, publisher.creations)
        self.assertIn("Tests passed, waiting for dependency preparation", publisher.writes[0])
        self.assertIn("Regenerate verification-metadata.xml (apple)", publisher.writes[0])
        self.assertIn("https://github.test/run/42", publisher.writes[0])
        self.assertNotIn("unknown job", publisher.writes[0])
        self.assertIn("✅ CI passed", publisher.body)
        self.assertNotIn("waiting for", publisher.body)

        data = source | {"jobs": jobs, "preparation": prep}
        self.assertTrue(MODULE.RENDER.waiting_for_preparation(data))
        for changed in ({"head_sha": "old"}, {"authoritative_error": "unknown"}, {"failed_jobs": True},
                        {"status": "completed", "category": "success"}, {"conclusion": "cancelled"}):
            self.assertFalse(MODULE.RENDER.waiting_for_preparation(data | {"preparation": prep | changed}))
        for invalid in (jobs[1:], jobs + [gate], [jobs[0] | {"run_attempt": 2}] + jobs[1:],
                        [jobs[0] | {"status": "in_progress"}] + jobs[1:],
                        [job()] + jobs[1:], jobs[:-1] + [gate | {"steps": gate["steps"][1:]}]):
            self.assertFalse(MODULE.RENDER.waiting_for_preparation(data | {"jobs": invalid}))
        gate["steps"][1]["status"] = "queued"
        self.assertFalse(MODULE.RENDER.waiting_for_preparation(data))

    def test_stale_lane_identity_and_early_failures_never_look_like_a_wait(self):
        prep = run(number=42) | {"category": "pending"}
        lane = job(name="Regenerate verification-metadata.xml (apple)")
        for invalid in ({"run_attempt": 2}, {"head_sha": "old"}, {"run_id": 41}):
            api = FakeApi([{"jobs": [lane | invalid]}])
            result = MODULE.preparation_snapshot(api, prep)
            self.assertEqual("evidence_unavailable", result["category"])
            self.assertNotIn("active_lanes", result)
        for conclusion in ("cancelled", "failure"):
            api = FakeApi([{"jobs": [lane | {"conclusion": conclusion}]}])
            result = MODULE.preparation_snapshot(api, prep)
            body = MODULE.RENDER.render(run() | {"preparation": result}, "url", "owner/repo", "1")
            self.assertIn("Dependency preparation needs attention", body)
            self.assertNotIn("Tests passed", body)

    def test_real_log_classification_drives_only_local_current_pr_actions(self):
        sha = "a" * 40
        source = pr(sha)
        source["head"]["repo"]["full_name"] = "owner/repo"
        source["base"]["ref"] = "master"
        ci = run(status="completed", conclusion="failure", sha=sha)
        for line, expected in (
            ("artifact is not listed in the verification metadata", "regen-verification-metadata.yml"),
            ("The following files had format violations", "format_fix.yml"),
            ("Dependency verification failed", None),
            ("artifact is not listed in the verification metadata. Checksum mismatch", None),
            ("Plugin [id: 'example'] was not found (could not resolve plugin artifact 'example')", "run rerun"),
        ):
            for repo in ("owner/repo", "fork/repo"):
                source["head"]["repo"]["full_name"] = repo
                _, publisher = watch([{"pr": source, "run": ci,
                    "jobs": [job(name="Repository Checks", step="Run Spotless Check")],
                    "downloads": {"actions/jobs/10/logs": f"2026-09-17T12:01:30Z ##[error]{line}".encode()}}])
                if expected and repo == "owner/repo":
                    self.assertIn(expected, publisher.body)
                else:
                    self.assertNotIn("From your terminal", publisher.body)


if __name__ == "__main__":
    unittest.main()
