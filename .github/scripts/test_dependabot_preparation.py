#!/usr/bin/env python3
"""Exercise approvals, stale evidence, retry limits and preparation gate failures."""

from __future__ import annotations

import copy
import importlib.util
import contextlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path
from unittest.mock import Mock
from unittest.mock import patch
from urllib.error import HTTPError


def load(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), Path(__file__).with_name(f"{name}.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


MODULE = load("dependabot-preparation")
STAGE = load("stage-dependabot-preparation")
SHA = "a" * 40
SHUTDOWN = "##[error]The runner has received a shutdown signal.\n##[error]Process completed with exit code 143.\n"


class DependabotPreparationTest(unittest.TestCase):
    def setUp(self):
        # Expected rejection tests must not emit real workflow error annotations.
        capture = contextlib.ExitStack()
        capture.enter_context(contextlib.redirect_stdout(io.StringIO()))
        capture.enter_context(contextlib.redirect_stderr(io.StringIO()))
        self.addCleanup(capture.close)

    def fixture(self):
        api = Mock(repository="owner/repo")
        upstream = dict(id=12, run_number=12, run_attempt=1, event="pull_request", status="completed",
                        conclusion="failure", path=f".github/workflows/{MODULE.WORKFLOW}", head_sha=SHA,
                        head_branch="dependabot/gradle/example", head_repository={"full_name": "owner/repo"})
        pr = dict(number=7, state="open", user={"login": "dependabot[bot]"},
                  head={"sha": SHA, "ref": upstream["head_branch"], "repo": {"full_name": "owner/repo"}},
                  base={"repo": {"full_name": "owner/repo"}})
        failed = dict(id=99, name="Regenerate verification-metadata.xml", conclusion="failure",
                      steps=[{"name": "Regenerate verification metadata", "conclusion": "failure"}])
        states = {"actions/runs/12": upstream, "pulls/7": pr}
        api.get.side_effect = lambda path: copy.deepcopy(states[path])
        api.pages.side_effect = lambda path, key=None: [copy.deepcopy(failed)] if path.endswith("/jobs") else [copy.deepcopy(upstream)]
        api.download.return_value = SHUTDOWN.encode()
        reconcile = Mock(MAX_LOG=10000)
        reconcile.resolve_pr.return_value = 7
        reconcile.RENDER.failed_steps.side_effect = lambda job: [step for step in job["steps"] if step["conclusion"] == "failure"]
        return api, reconcile, upstream, pr, failed

    def test_current_shutdown_retries_once_and_never_checks_out_source(self):
        api, reconcile, _, _, _ = self.fixture()
        self.assertTrue(MODULE.recover(api, 12, reconcile))
        api.post.assert_called_once_with("actions/runs/12/rerun")

    def test_second_attempt_closed_pr_fork_or_human_never_retries(self):
        for variation in ("attempt", "closed", "fork", "run_fork", "human", "dispatch", "cancelled"):
            api, reconcile, run, pr, _ = self.fixture()
            if variation == "attempt": run["run_attempt"] = 2
            if variation == "closed": pr["state"] = "closed"
            if variation == "fork": pr["head"]["repo"]["full_name"] = "fork/repo"
            if variation == "run_fork": run["head_repository"]["full_name"] = "fork/repo"
            if variation == "human": pr["user"]["login"] = "human"
            if variation == "dispatch": run["event"] = "workflow_dispatch"
            if variation == "cancelled": run["conclusion"] = "cancelled"
            with self.subTest(variation=variation):
                self.assertFalse(MODULE.recover(api, 12, reconcile))
                api.post.assert_not_called()

    def test_rebase_during_log_download_invalidates_recovery(self):
        api, reconcile, _, pr, _ = self.fixture()
        def download(*args):
            pr["head"]["sha"] = "b" * 40
            return SHUTDOWN.encode()
        api.download.side_effect = download
        self.assertFalse(MODULE.recover(api, 12, reconcile))
        api.post.assert_not_called()

    def test_newer_run_or_retry_during_download_invalidates_recovery(self):
        for variation in ("newer", "retry"):
            api, reconcile, run, _, _ = self.fixture()
            if variation == "newer":
                original = api.pages.side_effect
                api.pages.side_effect = lambda path, key=None: original(path, key) if path.endswith("/jobs") else [dict(run, run_number=13)]
            else:
                def download(*args):
                    run["run_attempt"] = 2
                    return SHUTDOWN.encode()
                api.download.side_effect = download
            with self.subTest(variation=variation):
                self.assertFalse(MODULE.recover(api, 12, reconcile))
                api.post.assert_not_called()

    def test_policy_formatting_and_build_errors_do_not_retry_even_with_shutdown(self):
        for reason in ("Regeneration changed checksums", "Dependency-verification configuration changed",
                       "##[error]This bump adds or removes dependency coordinates", "> Task :module:compile FAILED",
                       "The following files had format violations", "Component has conflicting requirements",
                       "Dependency verification failed"):
            api, reconcile, _, _, _ = self.fixture()
            api.download.return_value = (reason + "\n" + SHUTDOWN).encode()
            with self.subTest(reason=reason):
                self.assertFalse(MODULE.recover(api, 12, reconcile))
                api.post.assert_not_called()

    def test_echoed_retry_classification_is_not_shutdown_evidence(self):
        log = "2026-10-01T03:00:00Z ##[group]Run status=143\n" + SHUTDOWN + "##[endgroup]\n* What went wrong:\nBuild error"
        self.assertNotEqual("operational_termination", MODULE.classify(log, "Regenerate verification metadata"))
        self.assertNotEqual("operational_termination", MODULE.classify("##[error]Process completed with exit code 143.", "Regenerate verification metadata"))

    def test_coordinate_step_shutdown_is_not_a_regeneration_retry(self):
        api, reconcile, _, _, failed = self.fixture()
        failed["steps"][0]["name"] = "Review dependency coordinate changes"
        self.assertFalse(MODULE.recover(api, 12, reconcile))

    def test_platform_lane_shutdown_remains_eligible_for_the_single_retry(self):
        api, reconcile, _, _, failed = self.fixture()
        failed["steps"][0]["name"] = "Resolve and record platform lane"
        self.assertTrue(MODULE.recover(api, 12, reconcile))
        api.post.assert_called_once_with("actions/runs/12/rerun")

    def test_recovery_accepts_each_known_matrix_name_and_the_legacy_name_only(self):
        names = sorted(MODULE.LANE_JOB_NAMES | {MODULE.LEGACY_LANE_JOB_NAME})
        for name in names:
            api, reconcile, _, _, failed = self.fixture()
            failed["name"] = name
            with self.subTest(name=name):
                self.assertTrue(MODULE.recover(api, 12, reconcile))
        api, reconcile, _, _, failed = self.fixture()
        failed["name"] = "Regenerate verification-metadata.xml (unknown)"
        self.assertFalse(MODULE.recover(api, 12, reconcile))
        api.post.assert_not_called()

    def test_fail_fast_retry_accepts_only_unstarted_cancelled_matrix_companions(self):
        failed = {"name": "Regenerate verification-metadata.xml (linux)", "conclusion": "failure"}
        cancelled = {"name": "Regenerate verification-metadata.xml (web)", "conclusion": "cancelled",
                     "started_at": None,
                     "steps": [{"name": "Resolve and record platform lane", "conclusion": "skipped",
                                "started_at": None}]}
        self.assertIsNotNone(MODULE.single_retryable_lane_failure([failed, cancelled]))

        executed = copy.deepcopy(cancelled)
        executed["steps"][0].update(started_at="2026-10-01T00:00:00Z", conclusion="cancelled")
        unknown = dict(cancelled, name="Regenerate verification-metadata.xml (mystery)")
        multiple_failures = [failed, dict(failed, name="Regenerate verification-metadata.xml (apple)")]
        missing_started_at = {key: value for key, value in cancelled.items() if key != "started_at"}
        missing_steps = {key: value for key, value in cancelled.items() if key != "steps"}
        for jobs in ([failed, executed], [failed, unknown], multiple_failures,
                     [failed, missing_started_at], [failed, missing_steps]):
            with self.subTest(jobs=jobs):
                self.assertIsNone(MODULE.single_retryable_lane_failure(jobs))

    def test_recovery_reruns_once_with_only_an_unstarted_cancelled_companion(self):
        api, reconcile, _, _, failed = self.fixture()
        failed.update(name="Regenerate verification-metadata.xml (linux)",
                      steps=[{"name": "Resolve and record platform lane", "conclusion": "failure"}])
        companion = {"id": 100, "name": "Regenerate verification-metadata.xml (web)",
                     "conclusion": "cancelled", "started_at": None,
                     "steps": [{"name": "Resolve and record platform lane", "conclusion": "skipped",
                                "started_at": None}]}
        api.pages.side_effect = lambda path, key=None: ([failed, companion] if "/attempts/" in path
                                                       else [{"run_number": 12}])
        self.assertTrue(MODULE.recover(api, 12, reconcile))
        api.post.assert_called_once_with("actions/runs/12/rerun")

    def test_approval_binds_head_baseline_versions_and_exact_delta(self):
        review = MODULE.graph_review("a:lib:1\n", "a:lib:2\nb:lib:1\n", SHA)
        self.assertEqual("coordinate_change", MODULE.check_graph(review, "", ""))
        self.assertEqual("reviewed_coordinate_change", MODULE.check_graph(review, SHA, review["digest"]))
        for altered in (MODULE.graph_review("a:lib:1\n", "a:lib:2\nb:lib:2\n", SHA),
                        MODULE.graph_review("a:lib:0\n", "a:lib:2\nb:lib:1\n", SHA),
                        MODULE.graph_review("a:lib:1\n", "a:lib:2\nb:lib:1\n", "b" * 40)):
            with self.assertRaises(ValueError):
                MODULE.check_graph(altered, SHA, review["digest"])
        with self.assertRaises(ValueError):
            MODULE.check_graph(review, SHA, "")

    def test_version_only_drift_is_automatic_but_additions_and_removals_require_review(self):
        review = MODULE.graph_review("a:lib:1\n", "a:lib:2\n", SHA)
        self.assertEqual("version_only", MODULE.check_graph(review, "", ""))
        review = MODULE.graph_review("a:lib:1\nb:lib:1\n", "a:lib:2\n", SHA)
        self.assertEqual(["b:lib"], review["removed"])
        self.assertEqual("coordinate_change", MODULE.check_graph(review, "", ""))

    def test_review_contains_exact_full_graph_and_is_order_independent(self):
        a = MODULE.graph_review("a:l:1\nb:l:1\n", "a:l:2\nb:l:1\n", SHA)
        b = MODULE.graph_review("b:l:1\na:l:1\n", "b:l:1\na:l:2\n", SHA)
        self.assertEqual(a["digest"], b["digest"])
        with tempfile.TemporaryDirectory() as directory:
            MODULE.write_review(a, Path(directory), "branch")
            self.assertIn('"a:l:2"', (Path(directory) / "graph-review.json").read_text())

    def test_review_only_publishes_coordinate_delta_without_treating_review_as_approval(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            before, after = root / "before.txt", root / "after.txt"
            out, github_output = root / "review", root / "output"
            before.write_text("g:a:1\n")
            after.write_text("g:a:2\ng:b:1\n")
            with patch.object(sys, "argv", [
                str(Path(__file__).with_name("dependabot-preparation.py")),
                "--before", str(before), "--after", str(after), "--head-sha", SHA,
                "--output", str(out), "--review-only",
            ]), patch.dict(MODULE.os.environ, {"GITHUB_OUTPUT": str(github_output)}):
                self.assertEqual(0, MODULE.main())
            review = json.loads((out / "graph-review.json").read_text())
            self.assertEqual(["g:b"], review["added"])
            self.assertIn("classification=coordinate_change", github_output.read_text())

    def test_review_summary_escapes_untrusted_coordinate_markdown(self):
        review = MODULE.graph_review("", "group:artifact`[link](https://example.invalid):1\n", SHA)
        with tempfile.TemporaryDirectory() as directory:
            MODULE.write_review(review, Path(directory), "branch")
            summary = (Path(directory) / "graph-review.md").read_text()
            self.assertIn("&#96;[link](https://example.invalid)", summary)

    def test_stage_rejects_unrelated_tracked_changes(self):
        self.assertEqual(["module/Foo.kt", "README.md"], STAGE.allowed_files(b"module/Foo.kt\0", b"module/Foo.kt\0README.md\0"))
        for recorded, changed in ((b"", b".github/workflows/ci.yml\0"), (b"secrets.txt\0", b"secrets.txt\0")):
            with self.assertRaises(ValueError):
                STAGE.allowed_files(recorded, changed)

    def test_trusted_writer_rejects_workflow_patches_and_file_modes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "source"
            source.mkdir()
            for name in STAGE.GENERATED | STAGE.VERSION_INPUTS | {"build.gradle.kts", "Makefile"}:
                file = source / name
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text("original\n")
            self.git(source, "init", "-q")
            self.git(source, "add", ".")
            self.git(source, "commit", "-qm", "candidate")
            tools = Path(__file__).with_name("stage-dependabot-preparation.py").resolve()
            recorded = root / "formatting-files"
            recorded.write_bytes(b"build.gradle.kts\0")
            prepared = root / "prepared.patch"

            def apply():
                return subprocess.run(
                    [sys.executable, "-I", str(tools), str(recorded), "--apply-prepared", str(prepared)],
                    cwd=source, capture_output=True, text=True, check=False,
                )

            prepared.touch()
            result = apply()
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual("", self.git(source, "diff"))

            for name, diagnostic in (("Makefile", "outside its allowlist"),
                                     ("build.gradle.kts", "changes file modes")):
                file = source / name
                file.write_text("changed\n")
                if name.endswith(".kts"):
                    file.chmod(0o755)
                prepared.write_text(self.git(source, "diff", "--binary"))
                self.git(source, "restore", "--", name)
                result = apply()
                self.assertNotEqual(0, result.returncode)
                self.assertIn(diagnostic, result.stderr)
                self.assertEqual("", self.git(source, "diff"))

            (source / "build.gradle.kts").write_text("formatted\n")
            prepared.write_text(self.git(source, "diff", "--binary"))
            self.git(source, "restore", "--", "build.gradle.kts")
            result = apply()
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual("formatted\n", (source / "build.gradle.kts").read_text())
            self.assertEqual("original\n", (source / "Makefile").read_text())

    @staticmethod
    def git(repo, *arguments):
        return subprocess.check_output(
            ["git", "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
             "-c", "commit.gpgsign=false", "-c", "core.fileMode=true", *arguments],
            cwd=repo, text=True, stderr=subprocess.PIPE,
        )

    def test_readme_step_ignores_candidate_tools(self):
        tools = Path(__file__).resolve().parents[2]
        workflow = (tools / ".github/workflows/regen-verification-metadata.yml").read_text()
        step = workflow.split("- name: Update generated documentation", 1)[1]
        command = step.split("run: ", 1)[1].splitlines()[0]
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            readme = source / "README.md"
            readme.write_text(
                "# Fixture\n\n<!-- START_VERSIONS -->\nStale versions\n<!-- END_VERSIONS -->\n\nFooter\n"
            )
            (source / "gradle/wrapper").mkdir(parents=True)
            (source / "gradle/libs.versions.toml").write_text(
                '[versions]\norg-jetbrains-kotlin = "2.0.0"\ncomposeBom = "2026.01.00"\n'
                'dev-zacsweers-metro = "1.5.1"\nandroidx-room = "2.8.0"\n'
            )
            (source / "gradle/wrapper/gradle-wrapper.properties").write_text(
                "distributionUrl=https://services.gradle.org/distributions/gradle-9.0.0-bin.zip\n"
            )
            (source / "scripts").mkdir()
            (source / "scripts/update_readme_versions.sh").write_text("touch executed-candidate-script\n")
            (source / "Makefile").write_text("update-docs:\n\ttouch executed-candidate-make\n")
            result = subprocess.run(
                ["bash", "-c", command], cwd=source, env=os.environ | {"TRUSTED_TOOLS": str(tools)},
                capture_output=True, text=True,
            )
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual([], list(source.glob("executed-candidate-*")))
            self.assertEqual(
                "# Fixture\n\n<!-- START_VERSIONS -->\n"
                "| Tech | Version |\n| :--- | :--- |\n"
                "| **Kotlin** | 2.0.0 |\n| **Gradle** | 9.0.0 |\n"
                "| **Compose BOM** | 2026.01.00 |\n| **Metro DI** | 1.5.1 |\n"
                "| **Room DB** | 2.8.0 |\n"
                "<!-- END_VERSIONS -->\n\nFooter\n",
                readme.read_text(),
            )

    def test_push_step_scopes_key_and_leases_the_exact_source(self):
        workflow = Path(__file__).resolve().parents[1] / "workflows/regen-verification-metadata.yml"
        step = workflow.read_text().split("- name: Push generated output", 1)[1].split(
            "- name: Verify published PR head", 1
        )[0]
        push = textwrap.dedent(step.split("run: |\n", 1)[1])
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source = root / "source"
            source.mkdir()
            remote = root / "remote.git"
            self.git(root, "init", "--bare", "-q", str(remote))
            self.git(source, "init", "-q")
            self.git(source, "commit", "--allow-empty", "-qm", "source")
            source_sha = self.git(source, "rev-parse", "HEAD").strip()
            self.git(source, "push", str(remote), "HEAD:refs/heads/feature")
            self.git(source, "commit", "--allow-empty", "-qm", "generated")
            output_sha = self.git(source, "rev-parse", "HEAD").strip()
            binary = root / "bin"
            binary.mkdir()
            git_stub = binary / "git"
            git_stub.write_text(f"""#!{sys.executable}
import os, pathlib, shlex, sys
git = {shutil.which("git")!r}
args = sys.argv[1:]
if args[:3] == ["-c", "core.hooksPath=/dev/null", "push"]:
    assert "DEPLOY_KEY" not in os.environ
    ssh = shlex.split(os.environ.pop("GIT_SSH_COMMAND"))
    key = pathlib.Path(ssh[ssh.index("-i") + 1])
    assert key.read_text() == "fixture-key\\n"
    assert key.stat().st_mode & 0o777 == 0o600
    assert "StrictHostKeyChecking=yes" in ssh
    args[-2] = {str(remote)!r}
os.execv(git, [git, *args])
""")
            git_stub.chmod(0o755)
            environment = os.environ | {
                "PATH": f"{binary}:{os.environ['PATH']}", "RUNNER_TEMP": str(root),
                "BRANCH": "feature", "DEFAULT_BRANCH": "master", "SOURCE_SHA": source_sha,
                "OUTPUT_SHA": output_sha, "DEPLOY_KEY": "fixture-key", "GITHUB_REPOSITORY": "owner/repo",
            }
            result = subprocess.run(["bash", "-c", push], cwd=source, env=environment,
                                    capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(output_sha, self.git(remote, "rev-parse", "refs/heads/feature").strip())
            self.git(source, "reset", "--hard", source_sha)
            self.git(source, "commit", "--allow-empty", "-qm", "stale writer output")
            environment["OUTPUT_SHA"] = self.git(source, "rev-parse", "HEAD").strip()
            result = subprocess.run(["bash", "-c", push], cwd=source, env=environment,
                                    capture_output=True, text=True)
            self.assertNotEqual(0, result.returncode)
            self.assertIn("stale info", result.stderr)
            self.assertEqual(output_sha, self.git(remote, "rev-parse", "refs/heads/feature").strip())
            self.assertEqual([], list(root.glob("dependency-push.*")))

    def test_ci_gate_requires_preparation_for_gradle_but_not_actions_only(self):
        api, reconcile, _, _, _ = self.fixture()
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        api.pages.side_effect = None
        for result in (None, {"status": "in_progress", "conclusion": None}, {"status": "completed", "conclusion": "failure"}):
            reconcile.preparation_current.return_value = result
            self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile))
        reconcile.preparation_current.return_value = {"id": 10, "run_attempt": 1, "status": "completed",
            "conclusion": "success", "authoritative_valid": True, "result": {"output_sha": SHA}}
        self.assertTrue(MODULE.require_prepared_head(api, 7, reconcile))
        api.pages.return_value = [{"filename": ".github/workflows/ci.yml"}]
        reconcile.preparation_current.return_value = None
        self.assertTrue(MODULE.require_prepared_head(api, 7, reconcile))

    def test_gate_fails_fast_and_records_durable_pending_identity(self):
        api, reconcile, _, _, _ = self.fixture()
        api.pages.side_effect = None
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        reconcile.preparation_current.return_value = {
            "id": 12, "run_attempt": 1, "status": "in_progress", "conclusion": None,
        }
        output = io.StringIO()
        with patch.dict(os.environ, {"GITHUB_RUN_ID": "99", "GITHUB_RUN_ATTEMPT": "1"}):
            with contextlib.redirect_stdout(output):
                self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile, SHA))
        self.assertEqual(1, reconcile.preparation_current.call_count)
        self.assertIn(
            f"DEPENDENCY_PREPARATION_PENDING ci_run_id=99 ci_attempt=1 prep_run_id=12 prep_attempt=1 head={SHA}",
            output.getvalue(),
        )

    def test_gate_rechecks_pr_head_after_final_authoritative_selection(self):
        api, reconcile, _, pr, _ = self.fixture()
        api.pages.side_effect = None
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        current = {"id": 22, "run_attempt": 1, "status": "completed", "conclusion": "success",
                   "authoritative_valid": True, "result": {"output_sha": SHA}}
        count = 0
        def select(_api, _pr):
            nonlocal count
            count += 1
            if count == 2:
                pr["head"]["sha"] = "b" * 40
            return dict(current)
        reconcile.preparation_current.side_effect = select
        self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile, SHA))

    def test_gate_never_accepts_missing_or_invalid_result(self):
        api, reconcile, _, _, _ = self.fixture()
        api.pages.side_effect = None
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        invalid = {"id": 44, "run_attempt": 1, "status": "completed", "conclusion": "failure",
                   "run_conclusion": "success", "category": "evidence_unavailable", "authoritative_valid": False}
        reconcile.preparation_current.return_value = invalid
        self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile, SHA))
        self.assertEqual(1, reconcile.preparation_current.call_count)

    def test_gate_prints_explicit_manual_investigation_message_for_repeat_shutdown(self):
        api, reconcile, _, _, _ = self.fixture()
        api.pages.side_effect = None
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        reconcile.preparation_current.return_value = {
            "id": 12, "run_attempt": 2, "status": "completed", "conclusion": "failure"
        }
        reconcile.preparation_snapshot.return_value = {"category": "manual_investigation_required"}
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile, SHA))
        self.assertIn(MODULE.PREPARATION_GATE_FAILURE, output.getvalue())
        self.assertIn("did not meet the automatic recovery conditions", output.getvalue())
        self.assertIn("manual investigation is required", output.getvalue())

    def test_manual_investigation_gate_failure_can_refresh_after_new_valid_preparation(self):
        api, reconcile, _, _, _ = self.fixture()
        api.pages.side_effect = None
        api.pages.return_value = [{"filename": "gradle/libs.versions.toml"}]
        reconcile.preparation_current.return_value = {
            "id": 12, "run_attempt": 2, "status": "completed", "conclusion": "failure"
        }
        reconcile.preparation_snapshot.return_value = {"category": "manual_investigation_required"}
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            self.assertFalse(MODULE.require_prepared_head(api, 7, reconcile, SHA))
        self.assertIn(MODULE.PREPARATION_GATE_FAILURE, output.getvalue())

        api, reconcile, _, _ = self.gate_refresh_fixture()
        reconcile.preparation_current.return_value = {
            "id": 45, "run_attempt": 1, "authoritative_valid": True,
            "result": {"output_sha": SHA},
        }
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")

    def gate_refresh_fixture(self):
        api = Mock(repository="owner/repo")
        source = {"id": 44, "path": f".github/workflows/{MODULE.WORKFLOW}", "event": "workflow_dispatch",
                  "status": "completed", "conclusion": "success", "head_sha": SHA,
                  "head_branch": "dependabot/gradle/example", "head_repository": {"full_name": "owner/repo"},
                  "display_title": "Dependency preparation | mode=write | ref=dependabot/gradle/example"}
        pr = {"number": 7, "state": "open", "user": {"login": "dependabot[bot]"},
              "head": {"sha": SHA, "ref": source["head_branch"], "repo": {"full_name": "owner/repo"}},
              "base": {"repo": {"full_name": "owner/repo"}}}
        ci = {"id": 99, "run_attempt": 1, "status": "completed", "conclusion": "failure", "head_sha": SHA}
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/44" else pr)
        gate_jobs = [{"id": index + 10, "name": name, "conclusion": "success", "steps": []}
                     for index, name in enumerate(sorted(load("reconcile-ci-report").CI_REQUIRED_JOBS - {"CI Gate"}))]
        gate_jobs.append({"id": 5, "name": "CI Gate", "conclusion": "failure",
                          "steps": [{"name": "Verify dependency preparation result", "conclusion": "failure"}]})
        api.pages.side_effect = lambda path, key=None: ([copy.deepcopy(pr)] if path.startswith("pulls?") else
            copy.deepcopy(gate_jobs) if path.endswith("/jobs") else [])
        api.download.return_value = (
            f"DEPENDENCY_PREPARATION_PENDING ci_run_id=99 ci_attempt=1 prep_run_id=44 prep_attempt=1 head={SHA}\n"
            f"::error::{MODULE.PREPARATION_GATE_FAILURE}"
        ).encode()
        reconcile = Mock(MAX_LOG=1000)
        reconcile.resolve_pr.return_value = 7
        reconcile.CI_REQUIRED_JOBS = load("reconcile-ci-report").CI_REQUIRED_JOBS
        reconcile.RENDER.failed_steps.side_effect = lambda job: [step for step in job.get("steps", []) if step.get("conclusion") == "failure"]
        reconcile.preparation_mode.return_value = "write"
        reconcile.preparation_current.return_value = {"id": 44, "run_attempt": 1, "authoritative_valid": True,
            "result": {"output_sha": SHA}}
        reconcile.current.return_value = (copy.deepcopy(pr), copy.deepcopy(ci))
        return api, reconcile, pr, ci

    def ci_run_source(self, *, run_id=99, head_sha=SHA, run_attempt=1):
        return {
            "id": run_id, "path": ".github/workflows/ci.yml", "event": "pull_request",
            "status": "completed", "conclusion": "failure", "head_sha": head_sha,
            "run_attempt": run_attempt, "head_branch": "dependabot/gradle/example",
            "head_repository": {"full_name": "owner/repo"},
        }

    def test_gate_refresh_reruns_only_solo_preparation_failure(self):
        api, reconcile, _, _ = self.gate_refresh_fixture()
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")

    def test_preparation_first_event_is_recovered_by_the_later_ci_completion(self):
        api, reconcile, pr, ci = self.gate_refresh_fixture()
        ci["status"] = "in_progress"
        reconcile.current.return_value = (copy.deepcopy(pr), copy.deepcopy(ci))
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

        ci["status"] = "completed"
        reconcile.current.return_value = (copy.deepcopy(pr), copy.deepcopy(ci))
        source = self.ci_run_source()
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/99" else pr)
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 99, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")

    def test_ci_first_event_waits_for_a_recovered_authoritative_preparation_attempt(self):
        api, reconcile, pr, _ = self.gate_refresh_fixture()
        source = self.ci_run_source()
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/99" else pr)
        reconcile.preparation_current.return_value = {
            "id": 44, "run_attempt": 1, "authoritative_valid": False,
        }
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 99, reconcile))
        api.post.assert_not_called()

        prep_source = {
            "id": 44, "path": f".github/workflows/{MODULE.WORKFLOW}", "event": "workflow_dispatch",
            "status": "completed", "conclusion": "failure", "head_sha": SHA,
            "head_branch": "dependabot/gradle/example", "head_repository": {"full_name": "owner/repo"},
            "display_title": "Dependency preparation | mode=write | ref=dependabot/gradle/example",
        }
        api.get.side_effect = lambda path: copy.deepcopy(
            source if path == "actions/runs/99" else prep_source if path == "actions/runs/44" else pr)
        reconcile.preparation_current.return_value = {
            "id": 45, "run_attempt": 2, "authoritative_valid": True,
            "result": {"output_sha": SHA},
        }
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")

    def test_refresh_rejects_superseded_heads_runs_and_attempts(self):
        api, reconcile, pr, ci = self.gate_refresh_fixture()
        source = self.ci_run_source(run_id=98)
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/98" else pr)
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 98, reconcile))
        api.post.assert_not_called()

        source = self.ci_run_source(run_attempt=1)
        ci["run_attempt"] = 2
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/99" else pr)
        reconcile.current.return_value = (copy.deepcopy(pr), copy.deepcopy(ci))
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 99, reconcile))
        api.post.assert_not_called()

        source = self.ci_run_source(head_sha="b" * 40)
        ci["run_attempt"] = 1
        api.get.side_effect = lambda path: copy.deepcopy(source if path == "actions/runs/99" else pr)
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 99, reconcile))
        api.post.assert_not_called()

    def retried_gate_fixture(self, *, preparation_finished):
        api, reconcile, pr, ci = self.gate_refresh_fixture()
        first_attempt_jobs = api.pages("actions/runs/99/attempts/1/jobs", "jobs")
        gate = next(job for job in first_attempt_jobs if job["name"] == "CI Gate")
        retried_gate = dict(gate, id=6, run_attempt=2, started_at="2026-12-02T05:10:00Z")
        ci["run_attempt"] = 2
        ci_source = self.ci_run_source(run_attempt=2)
        prep_source = api.get("actions/runs/44")
        api.get.side_effect = {
            "actions/runs/44": prep_source, "actions/runs/99": ci_source, "pulls/7": pr,
        }.__getitem__
        endpoint_data = {
            "actions/runs/99/attempts/2/jobs": [retried_gate],
            "actions/runs/99/jobs?filter=all": [*first_attempt_jobs, retried_gate],
            "actions/workflows/ci.yml/runs?event=pull_request&status=completed": [ci_source],
        }

        def pages(path, key=None, **options):
            return copy.deepcopy(endpoint_data[path])

        api.pages.side_effect = pages
        api.download.return_value = (
            f"DEPENDENCY_PREPARATION_PENDING ci_run_id=99 ci_attempt=2 prep_run_id=44 prep_attempt=1 head={SHA}\n"
            f"::error::{MODULE.PREPARATION_GATE_FAILURE}"
        ).encode()
        actual = load("reconcile-ci-report")
        reconcile.effective_jobs.side_effect = actual.effective_jobs
        reconcile.timestamp.side_effect = actual.timestamp
        reconcile.current.return_value = (pr, ci)
        reconcile.preparation_current.return_value["updated_at"] = preparation_finished
        return api, reconcile

    def test_preparation_finishing_after_retried_gate_started_recovers_it(self):
        for source_run in (44, 99):
            with self.subTest(source_run=source_run):
                api, reconcile = self.retried_gate_fixture(preparation_finished="2026-12-02T05:11:00Z")

                self.assertTrue(MODULE.refresh_failed_ci_gate(api, source_run, reconcile))
                api.post.assert_called_once_with("actions/jobs/6/rerun")

    def test_failed_gate_rerun_waits_for_sweep_if_preparation_already_finished(self):
        api, reconcile = self.retried_gate_fixture(preparation_finished="2026-12-02T05:09:00Z")

        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 99, reconcile))
        api.post.assert_not_called()
        self.assertEqual(1, MODULE.recover_pending_ci_gates(api, reconcile))
        api.post.assert_called_once_with("actions/jobs/6/rerun")

    def test_retried_gate_rejects_pending_marker_from_a_different_attempt(self):
        api, reconcile = self.retried_gate_fixture(preparation_finished="2026-12-02T05:11:00Z")
        api.download.return_value = api.download.return_value.replace(b"ci_attempt=2", b"ci_attempt=1")

        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_refresh_requires_the_durable_pending_marker(self):
        api, reconcile, _, _ = self.gate_refresh_fixture()
        api.download.return_value = f"::error::{MODULE.PREPARATION_GATE_FAILURE}".encode()
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_scheduled_recovery_has_fixed_scan_and_retry_limits(self):
        api = Mock(repository="owner/repo")
        api.pages.return_value = [{
            "id": run_id, "path": MODULE.CI_WORKFLOW, "event": "pull_request", "status": "completed",
            "run_attempt": 1, "conclusion": "failure", "head_branch": f"dependabot/gradle/pkg{run_id}",
            "head_sha": f"{run_id:040x}",
        } for run_id in range(10)]
        with patch.object(MODULE, "refresh_failed_ci_gate", return_value=True) as refresh:
            recovered = MODULE.recover_pending_ci_gates(api, Mock())
        self.assertEqual(MODULE.PENDING_GATE_RECOVERY_LIMIT, recovered)
        self.assertEqual(MODULE.PENDING_GATE_RECOVERY_LIMIT, refresh.call_count)
        api.pages.assert_called_once_with(
            "actions/workflows/ci.yml/runs?event=pull_request&status=completed", "workflow_runs",
            max_items=MODULE.PENDING_GATE_SCAN_LIMIT,
        )

    def test_scheduled_recovery_continues_after_candidate_api_error(self):
        api = Mock(repository="owner/repo")
        api.pages.return_value = [
            self.ci_run_source(run_id=98, head_sha="b" * 40),
            self.ci_run_source(run_id=99, run_attempt=2),
        ]
        reconcile = load("reconcile-ci-report")
        unavailable = HTTPError("https://api.github.com/", 503, "Unavailable", None, None)
        output = io.StringIO()
        with patch.object(MODULE, "refresh_failed_ci_gate", side_effect=[unavailable, True]) as refresh:
            with contextlib.redirect_stdout(output):
                self.assertEqual(1, MODULE.recover_pending_ci_gates(api, reconcile))

        self.assertEqual([98, 99], [call.args[1] for call in refresh.call_args_list])
        self.assertIn("run 98 (HTTPError)", output.getvalue())

    def test_gate_refresh_preserves_other_failures_and_stale_head(self):
        api, reconcile, _, _ = self.gate_refresh_fixture()
        api.pages.side_effect = lambda path, key=None: ([{"id": 5, "name": "CI Gate", "conclusion": "failure"},
            {"id": 6, "name": "Unit Tests", "conclusion": "failure"}] if path.endswith("/jobs") else [])
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_gate_refresh_invalidates_green_verdict_for_new_write_and_ignores_same_generation(self):
        api, reconcile, _, ci = self.gate_refresh_fixture()
        ci["conclusion"] = "success"
        names = sorted(load("reconcile-ci-report").CI_REQUIRED_JOBS - {"CI Gate"})
        green = [{"id": index + 10, "name": name, "conclusion": "success", "steps": []} for index, name in enumerate(names)]
        green.append({"id": 5, "name": "CI Gate", "conclusion": "success", "steps": []})
        api.pages.side_effect = lambda path, key=None: ([copy.deepcopy(_)] if path.startswith("pulls?") else
            copy.deepcopy(green) if path.endswith("/jobs") else [])
        reconcile.current.return_value = (copy.deepcopy(_), copy.deepcopy(ci))
        api.download.return_value = f"DEPENDENCY_PREPARATION_RESULT run_id=40 attempt=1 head={SHA}".encode()
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")
        api, reconcile, _, ci = self.gate_refresh_fixture()
        ci["conclusion"] = "success"
        api.pages.side_effect = lambda path, key=None: ([copy.deepcopy(_)] if path.startswith("pulls?") else
            copy.deepcopy(green) if path.endswith("/jobs") else [])
        reconcile.current.return_value = (copy.deepcopy(_), copy.deepcopy(ci))
        api.download.return_value = f"DEPENDENCY_PREPARATION_RESULT run_id=44 attempt=1 head={SHA}".encode()
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_gate_refresh_invalidates_same_marker_when_selected_evidence_is_no_longer_valid(self):
        api, reconcile, pr, ci = self.gate_refresh_fixture()
        ci["conclusion"] = "success"
        reconcile.current.return_value = (copy.deepcopy(pr), copy.deepcopy(ci))
        reconcile.preparation_current.return_value = {"id": 44, "run_attempt": 1,
            "authoritative_valid": False, "category": "evidence_unavailable"}
        names = sorted(load("reconcile-ci-report").CI_REQUIRED_JOBS - {"CI Gate"})
        green = [{"id": index + 10, "name": name, "conclusion": "success", "steps": []} for index, name in enumerate(names)]
        green.append({"id": 5, "name": "CI Gate", "conclusion": "success", "steps": []})
        api.pages.side_effect = lambda path, key=None: ([copy.deepcopy(pr)] if path.startswith("pulls?") else
            copy.deepcopy(green) if path.endswith("/jobs") else [])
        api.download.return_value = f"DEPENDENCY_PREPARATION_RESULT run_id=44 attempt=1 head={SHA}".encode()
        self.assertTrue(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_called_once_with("actions/jobs/5/rerun")

    def test_gate_refresh_ignores_experiments(self):
        api, reconcile, _, _ = self.gate_refresh_fixture()
        reconcile.preparation_mode.return_value = "candidate"
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_gate_refresh_rechecks_head_after_gate_log_download(self):
        api, reconcile, pr, _ = self.gate_refresh_fixture()
        def change_head(_path, _limit):
            pr["head"]["sha"] = "b" * 40
            return (
                f"DEPENDENCY_PREPARATION_PENDING ci_run_id=99 ci_attempt=1 prep_run_id=44 prep_attempt=1 head={SHA}\n"
                f"::error::{MODULE.PREPARATION_GATE_FAILURE}"
            ).encode()
        api.download.side_effect = change_head
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_gate_job_inventory_matches_ci_gate_needs(self):
        reconcile = load("reconcile-ci-report")
        root = Path(__file__).resolve().parents[2]
        workflow = (root / ".github/workflows/ci.yml").read_text()
        names = set(reconcile.re.findall(r"^    name: (.+)$", workflow, reconcile.re.MULTILINE))
        self.assertEqual(reconcile.CI_REQUIRED_JOBS, names)
        api, reconcile, pr, _ = self.gate_refresh_fixture()
        pr["head"]["sha"] = "b" * 40
        self.assertFalse(MODULE.refresh_failed_ci_gate(api, 44, reconcile))
        api.post.assert_not_called()

    def test_workflow_stages_formatting_before_writer_and_retains_safety_checks(self):
        root = Path(__file__).resolve().parents[2]
        flow = (root / ".github/workflows/regen-verification-metadata.yml").read_text()
        self.assertLess(flow.index("verification-metadata-before.xml"), flow.index("make verification-metadata-format"))
        self.assertLess(flow.index("make verification-metadata-format"), flow.index("- name: Resolve and record platform lane"))
        self.assertLess(flow.index("Reject changed recorded hashes"), flow.index("Stage and commit complete generated output"))
        self.assertIn('"$(git rev-parse FETCH_HEAD)" != "$PREPARATION_HEAD"', flow)
        self.assertIn("inputs.approved_graph_digest", flow)
        self.assertIn("cache-disabled:", flow)
        self.assertIn("max-parallel: 2", flow)
        self.assertIn("name: Regenerate verification-metadata.xml (${{ matrix.lane }})", flow)
        self.assertIn("GRADLE_RUNNER: ${{ matrix.gradle_runner || './gradlew' }}", flow)
        self.assertEqual(3, flow.count("./gradlew --max-workers=2"))
        managed_lane = flow.split("- lane: managed", 1)[1].split("- lane: apple", 1)[0]
        property_name = "android.experimental.testOptions.managedDevices.maxConcurrentDevices"
        self.assertIn(f"-P{property_name}=1", managed_lane)
        self.assertNotIn(property_name, (root / "gradle.properties").read_text())
        self.assertNotIn(property_name, (root / ".github/workflows/ci.yml").read_text())
        self.assertEqual(2, flow.count("-Xmx4g -XX:MaxMetaspaceSize=768m"))
        self.assertIn("/tmp/unit-kotlin-gc-*.log", flow)
        self.assertIn("dependency-preparation-resources-", flow)
        self.assertIn("for report in graph-review.json graph-review.md; do", flow)
        self.assertIn('"$RUNNER_TEMP/dependency-preparation/$report" "$destination/$report"', flow)
        self.assertEqual(1, flow.count("secrets.VERIFICATION_METADATA_DEPLOY_KEY"))
        for lane in ("linux", "web", "managed", "apple"):
            self.assertIn(f"lane: {lane}", flow)
        self.assertIn("needs: lanes", flow)
        self.assertIn("PREPARATION_HEAD", flow)
        self.assertIn("stage-dependabot-preparation.py", flow)
        self.assertNotIn("git add --", flow)
        caller = (root / ".github/workflows/verification-metadata-compare.yml").read_text()
        self.assertIn("  actions: read", caller)
        self.assertIn("  pull-requests: read", caller)
        self.assertNotIn("contents: write", caller)
        writer = flow.split("  merge-and-write:", 1)[1]
        self.assertIn("ref: ${{ github.event.repository.default_branch }}", writer)
        self.assertIn("path: preparation-tools\n          persist-credentials: false", writer)
        self.assertIn("path: preparation-source\n          persist-credentials: false", writer)
        self.assertIn('--apply-prepared "$evidence/linux/prepared.patch"', writer)
        self.assertNotIn("ssh-key:", writer)
        self.assertNotIn("run: make", writer)
        self.assertNotIn("python3 .github/scripts/", writer)
        push = writer.split("- name: Push generated output", 1)[1].split("- name: Verify published PR head", 1)[0]
        self.assertIn("DEPLOY_KEY: ${{ secrets.VERIFICATION_METADATA_DEPLOY_KEY }}", push)
        writer_mode = "(inputs.mode || 'write') == 'write'"
        self.assertIn('bash -eo pipefail "$TRUSTED_TOOLS/scripts/update_readme_versions.sh"', writer)
        self.assertIn(f"if: success() && {writer_mode}", flow)
        self.assertNotIn("github.event_name == 'pull_request') && secrets.VERIFICATION_METADATA_DEPLOY_KEY", flow)
        self.assertNotIn("pull_request_target", flow.split("on:", 1)[1])
        ci = (root / ".github/workflows/ci.yml").read_text()
        timeout = int(re.search(r"ci-gate:\n    name: CI Gate\n    timeout-minutes: (\d+)", ci).group(1))
        self.assertIn("--expected-head \"$EXPECTED_HEAD\"", ci)
        self.assertNotIn("--wait-seconds", ci)
        self.assertLessEqual(timeout, 360)
        self.assertEqual(360, timeout)
        reporter = (root / ".github/workflows/ci-report.yml").read_text()
        self.assertIn("- cron: '*/15 * * * *'", reporter)
        self.assertIn("github.event.action == 'completed'", reporter)
        self.assertIn("github.event.workflow_run.path == '.github/workflows/ci.yml'", reporter)
        self.assertIn("--recover-pending-gates", reporter)
        self.assertIn("PENDING_GATE_SCAN_LIMIT = 100", (root / ".github/scripts/dependabot-preparation.py").read_text())
        self.assertIn("PENDING_GATE_RECOVERY_LIMIT = 5", (root / ".github/scripts/dependabot-preparation.py").read_text())
        self.assertIn("-${{ steps.mode.outputs.graph }}-${{ matrix.lane }}", flow)
        self.assertIn("${{ inputs.mode == 'reference' && 'reference' || 'candidate' }}-linux", flow)
        self.assertIn("REQUESTED_MODE\" = reference", flow)
        self.assertIn("else echo 'graph=candidate'", flow)
        self.assertIn("steps.mode.outputs.value == 'write'", flow)
        self.assertIn("GRAPH_MODE: ${{ steps.mode.outputs.graph }}", flow)
        self.assertIn('if [ "$GRAPH_MODE" = candidate ]; then', flow)
        self.assertIn("assembled six supported debug AndroidTest APKs", flow)
        self.assertIn("ran ciGroupDebugAndroidTest on managed devices", flow)
        comparison = (root / ".github/workflows/verification-metadata-compare.yml").read_text()
        self.assertIn("needs: reference", comparison)
        self.assertIn("mode: candidate", comparison)
        self.assertIn("--require-equivalent", comparison)
        self.assertNotIn("secrets: inherit", comparison)
        makefile = (root / "Makefile").read_text()
        self.assertIn("verification-metadata-lane", makefile)
        self.assertIn("kmpJvmTest kmpMetadata kmpAndroidHostTest", makefile)
        self.assertIn("kmpBrowserTest", makefile)
        self.assertIn(":web-app:wasmJsBrowserDistribution", makefile)
        self.assertIn("ios-test", makefile)
        self.assertIn("ciGroupDebugAndroidTest", makefile)
        self.assertIn("verification-metadata: verification-metadata-candidate", makefile)
        self.assertEqual(4, makefile.count("$(VERIFICATION_METADATA_NATIVE_TASKS)"))

    def test_candidate_apk_inventory_covers_every_managed_device_opt_in_once(self):
        root = Path(__file__).resolve().parents[2]
        makefile = (root / "Makefile").read_text()
        settings = (root / "settings.gradle.kts").read_text()
        exclusions = re.search(r"(?ms)^val excludedDirNames\s*=\s*setOf\((.*?)^\s*\)", settings)
        self.assertIsNotNone(exclusions, "Could not read settings.gradle.kts module discovery exclusions")
        excluded = set(re.findall(r'"([^"]+)"', exclusions.group(1))) | {"bin"}
        opt_in_ids = (
            'id("billionbeers.android.managed.device")',
            'id("billionbeers.android.feature.uitest")',
        )
        modules = {}
        managed_device_convention = (
            root / "build-logic/convention/src/main/kotlin/billionbeers.android.managed.device.gradle.kts"
        ).read_text()
        managed_device_plugins = set(re.findall(
            r'pluginManager\.withPlugin\("([^"]+)"\)', managed_device_convention
        ))
        kmp_library_convention = (
            root / "build-logic/convention/src/main/kotlin/billionbeers.kmp.library.gradle.kts"
        ).read_text()
        kmp_android_plugin = re.search(r'id\("([^"]+)"\)', kmp_library_convention).group(1)
        for current, directories, filenames in os.walk(root):
            directories[:] = [
                name for name in directories if name not in excluded and not name.startswith(".")
            ]
            build_scripts = [name for name in filenames if name in {"build.gradle", "build.gradle.kts"}]
            for filename in build_scripts:
                script = Path(current) / filename
                relative = script.relative_to(root)
                if len(relative.parts) < 2:
                    continue
                source = re.sub(r"(?m)^\s*//.*$", "", script.read_text())
                if any(plugin in source for plugin in opt_in_ids):
                    module = ":" + ":".join(relative.parent.parts)
                    standalone_test_app = 'id("com.android.test")' in source
                    # The managed-device convention currently configures AGP application/library/
                    # dynamic-feature/test plugins. The KMP Android plugin is not among those
                    # callbacks, so KMP androidTest sources are not an active managed-device lane.
                    if ('id("billionbeers.kmp.library")' in source
                            and kmp_android_plugin not in managed_device_plugins):
                        continue
                    modules[module] = standalone_test_app

        self.assertTrue(modules, "No real managed-device modules were discovered")

        def tasks(variable):
            match = re.search(
                rf"(?ms)^{re.escape(variable)} := \\\n(.*?)(?=^[A-Z0-9_]+ :=|^\.PHONY)", makefile
            )
            self.assertIsNotNone(match, f"Missing explicit task inventory {variable}")
            return re.sub(r"\\\n", " ", match.group(1)).split()

        debug_tasks = tasks("VERIFICATION_METADATA_CANDIDATE_DEBUG_DEVICE_TASKS")
        smoke_tasks = tasks("VERIFICATION_METADATA_CANDIDATE_SMOKE_DEVICE_TASKS")
        failures = []
        for module, standalone_test_app in sorted(modules.items()):
            expected = (
                f"{module}:assembleReleaseSmoke" if standalone_test_app
                else f"{module}:assembleDebugAndroidTest"
            )
            matching = [task for task in debug_tasks if task.startswith(f"{module}:") and task in {
                f"{module}:assembleDebugAndroidTest",
                f"{module}:assembleReleaseSmoke",
            }]
            if matching != [expected]:
                failures.append(f"{module}: expected exactly {expected}, found {matching}")

        required_release_smoke = {
            ":app:assembleReleaseSmoke",
            ":app:assembleReleaseSmokeAndroidTest",
        }
        wrong_release_smoke_counts = {
            task: smoke_tasks.count(task) for task in sorted(required_release_smoke) if smoke_tasks.count(task) != 1
        }
        if wrong_release_smoke_counts:
            failures.append(f"app releaseSmoke APK variants must each occur once: {wrong_release_smoke_counts}")

        self.assertEqual([], failures, "Candidate metadata graph must explicitly cover managed-device modules:\n"
                         + "\n".join(failures))

    def test_preparation_workflows_have_independent_ref_scoped_concurrency(self):
        root = Path(__file__).resolve().parents[2]
        writer = (root / ".github/workflows/regen-verification-metadata.yml").read_text()
        review = (root / ".github/workflows/dependency-graph-review.yml").read_text()
        expected_group = (
            "group: dependency-verification-preparation-${{ github.workflow }}-"
            "${{ github.event.pull_request.head.repo.full_name || github.repository }}-"
            "${{ github.head_ref || github.ref_name }}"
        )

        for workflow in (writer, review):
            concurrency = workflow.split("concurrency:", 1)[1].split("jobs:", 1)[0]
            self.assertIn(expected_group, concurrency)
            self.assertIn("cancel-in-progress: false", concurrency)

        self.assertNotEqual(
            re.search(r"(?m)^name: (.+)$", writer).group(1),
            re.search(r"(?m)^name: (.+)$", review).group(1),
        )
        self.assertIn("if: github.event_name == 'workflow_dispatch' || (github.event_name == 'pull_request'", writer)
        self.assertIn("if: github.event.pull_request.user.login == 'dependabot[bot]'", review)
        self.assertIn("max-parallel: 2", writer)

    def test_actual_lane_dry_runs_cover_full_test_inventory_and_platform_tasks(self):
        root = Path(__file__).resolve().parents[2]

        def make_output(*arguments: str, recursive_environment: bool = False) -> str:
            environment = {
                key: value for key, value in os.environ.items()
                if key not in {"MAKEFLAGS", "MFLAGS", "MAKELEVEL", "MAKEOVERRIDES"}
            }
            if recursive_environment:
                environment.update(MAKEFLAGS="w", MAKELEVEL="1")
            return subprocess.run(
                ["make", "--no-print-directory", *arguments],
                cwd=root, env=environment, check=True, capture_output=True, text=True,
            ).stdout

        def make_dry_run(target: str, *, recursive_environment: bool = False) -> str:
            return make_output(
                "-n", "verification-metadata-lane", f"LANE={target}",
                "MODE=reference", "GRADLE_RUNNER=./gradlew",
                recursive_environment=recursive_environment,
            )

        def gradle_commands(output: str) -> list[str]:
            commands = []
            current = []
            for line in output.splitlines():
                if not current:
                    if "./gradlew" not in line:
                        continue
                    current.append(line.rstrip().removesuffix("\\").rstrip())
                else:
                    current.append(line.rstrip().removesuffix("\\").rstrip())
                if not line.rstrip().endswith("\\"):
                    commands.append(" ".join(current))
                    current = []
            if current:
                commands.append(" ".join(current))
            return commands

        test_commands = gradle_commands(make_output("-n", "test", "GRADLE_RUNNER=./gradlew"))
        self.assertTrue(test_commands, "make -n test did not print a Gradle command")
        test_plan = test_commands[0]
        test_tasks = set(re.findall(
            r"(?<![\w-])(:[\w:-]+:(?:jvmTest|allMetadataJar|testAndroidHostTest|test|wasmJsBrowserTest)|testDebugUnitTest)",
            test_plan,
        ))
        browser_tasks = {task for task in test_tasks if task.endswith(":wasmJsBrowserTest")}
        linux_tasks = make_dry_run("linux")
        web_tasks = make_dry_run("web")
        for task in test_tasks - browser_tasks:
            self.assertIn(task, linux_tasks, f"Linux metadata lane omits {task}")
        for task in browser_tasks:
            self.assertIn(task, web_tasks, f"Web metadata lane omits {task}")
        for task in ("assembleDebug", "verifyPaparazziDebug"):
            self.assertIn(task, linux_tasks)
        self.assertIn(":web-app:wasmJsBrowserDistribution", web_tasks)

        managed_output = make_dry_run("managed", recursive_environment=True)
        self.assertNotIn("Entering directory", managed_output)
        managed_commands = gradle_commands(managed_output)
        self.assertTrue(managed_commands, "managed lane dry run did not print a Gradle command")
        debug = next(command for command in managed_commands if "ciGroupDebugAndroidTest" in command)
        self.assertNotIn("releaseSmoke", debug)
        managed_plan = "\n".join(managed_commands)
        self.assertIn("-PappTestBuildType=releaseSmoke", managed_plan)
        self.assertIn("-Pandroid.testInstrumentationRunnerArguments.class=com.simtop.billionbeers.ReleaseConfidenceSmokeTest",
                      managed_plan)

        apple = make_dry_run("apple")
        self.assertIn(":desktop-app:checkRuntime", apple)
        for task in (":ios-shared:compileKotlinIosArm64", ":ios-shared:compileKotlinIosSimulatorArm64",
                     ":ios-shared:linkDebugFrameworkIosSimulatorArm64", ":ios-shared:linkDebugFrameworkIosArm64"):
            self.assertIn(task, apple)
        self.assertIn("kmpIosSimulatorTest", apple)
        self.assertNotIn(":ios-shared:iosSimulatorArm64Test", apple)


if __name__ == "__main__":
    unittest.main()
