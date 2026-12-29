#!/usr/bin/env python3

from __future__ import annotations

import importlib.util
import subprocess
import sys
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("render-ci-pr-comment.py")
SPEC = importlib.util.spec_from_file_location("render_ci_pr_comment", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = MODULE
SPEC.loader.exec_module(MODULE)


def job(name="Unit Tests", step="Run Unit Tests", conclusion="failure", **kwargs):
    return dict(name=name, conclusion=conclusion, html_url="https://github.test/job/1",
                steps=[{"name": step, "conclusion": conclusion}], **kwargs)


def render(jobs=(), **kwargs):
    return MODULE.render(dict(jobs=list(jobs), **kwargs), "https://github.test/run/1", "owner/repo", "1")


class RenderCiPrCommentTest(unittest.TestCase):
    def test_preparation_failure_is_visible_even_when_ci_passed(self):
        body = render(conclusion="success", preparation={"id": 12, "run_attempt": 1,
                      "conclusion": "failure", "category": "coordinate_change", "html_url": "https://github.test/prep"})
        self.assertIn("Dependency preparation needs attention", body)
        self.assertIn("exact head SHA and graph digest", body)
        self.assertNotIn("Previous failure details have been cleared", body)

    def test_repeat_verified_shutdown_has_distinct_manual_investigation_copy(self):
        body = render(conclusion="failure", preparation={"id": 12, "run_attempt": 2,
                      "status": "completed", "conclusion": "failure",
                      "category": "manual_investigation_required",
                      "html_url": "https://github.test/prep"})
        self.assertIn("Preparation shutdown needs manual investigation", body)
        self.assertIn("strict automatic recovery conditions were not met", body)
        self.assertIn("automatic recovery is limited to one eligible first attempt", body)

    def test_gradle_verification_is_not_diagnosed_as_a_format_fix(self):
        failed = job(name="Repository Checks", step="Run Spotless Check", diagnostics={
            "Run Spotless Check": {"error": "Dependency verification failed for configuration"}})
        body = render([failed])
        self.assertIn("before formatting could run", body)
        self.assertNotIn("**Reproduce:** `make format`", body)

    def test_green_but_behind_explains_strict_protection(self):
        body = render(conclusion="success", mergeable_state="behind")
        self.assertIn("Branch is behind master", body)
        self.assertIn("fresh CI", body)

    def test_coverage_only_failure_has_no_unrelated_evidence_or_test_diagnoses(self):
        failed = job(step="Coverage floor check", diagnostics={
            "Coverage floor check": {"error": "Line coverage 48.5% is below the floor 52.5%."},
        }, artifacts=[{"name": "unit-coverage-reports", "id": 1}, {"name": "instrumented-test-reports", "id": 2}])
        body = render([failed, job("CI Gate"), job("Screenshot Tests (Paparazzi)", conclusion="success"),
                       job("Instrumented Tests (Gradle Managed Device)", conclusion="success")])
        self.assertIn("Coverage floor check", body)
        self.assertIn("48.5%", body)
        self.assertIn("make coverage-check", body)
        self.assertIn("unit-coverage-reports", body)
        self.assertIn("CI Gate also failed", body)
        for unrelated in ("make test", "Instrumented", "Screenshot", "instrumented-test-reports", "No failed testcase", "### CI Gate"):
            self.assertNotIn(unrelated, body)

    def test_multiple_actual_failures_are_shown_once(self):
        body = render([job(), job("Screenshot Tests (Paparazzi)", "Verify Screenshot Tests"), job("CI Gate")], status="in_progress")
        self.assertEqual(1, body.count("### Unit Tests"))
        self.assertEqual(1, body.count("### Screenshot Tests"))
        self.assertIn("make screenshot-verify", body)
        self.assertIn("CI is still running", body)
        self.assertNotIn("Instrumented", body)
        self.assertNotIn("record_screenshots", body)

    def test_success_and_skipped_clear_all_old_failure_content(self):
        for conclusion, heading in (("success", "✅ CI passed"), ("skipped", "⏭️ CI skipped")):
            with self.subTest(conclusion=conclusion):
                body = render([job()], conclusion=conclusion)
                self.assertIn(heading, body)
                self.assertIn("failure details have been cleared", body)
                self.assertNotIn("### Unit Tests", body)
                self.assertNotIn("make test", body)

    def test_cancelled_and_timed_out_are_not_assertions(self):
        for conclusion in ("cancelled", "timed_out"):
            body = render([job(conclusion=conclusion)])
            self.assertIn(conclusion, body)
            self.assertIn("not evidence of a test assertion failure", body)
            self.assertNotIn("No failed testcase", body)

    def test_cancelled_tablet_journey_links_its_command_and_available_reports(self):
        failed = job(
            name="Instrumented Tests (Gradle Managed Device)",
            step="Run the expanded-width app journey on a managed tablet",
            conclusion="cancelled",
            artifacts=[{"name": "instrumented-test-reports", "id": 3}],
        )
        body = render([failed])
        self.assertIn("make ui-test-managed-tablet UI_TEST_CLASS=", body)
        self.assertIn("#expandedListDetailKeepsTheListVisibleAfterSelection", body)
        self.assertIn("instrumented-test-reports", body)

    def test_web_failure_has_reproduction_command_and_distribution_evidence(self):
        failed = job(
            name="Web Tests (Wasm/static)",
            step="Run Web browser and static distribution verification",
            artifacts=[
                {"name": "web-webpack-output", "id": 7},
                {"name": "web-smoke-evidence", "id": 8},
                {"name": "web-release-confidence", "id": 9},
            ],
        )
        body = render([failed, job("CI Gate")])
        self.assertIn("make web-verify", body)
        self.assertIn("web-webpack-output", body)
        self.assertIn("web-smoke-evidence", body)
        self.assertIn("web-release-confidence", body)
        self.assertNotIn("No failed testcase", body)

    def test_web_failure_does_not_invent_release_confidence_artifact(self):
        failed = job(
            name="Web Tests (Wasm/static)",
            step="Run Web browser and static distribution verification",
            artifacts=[{"name": "web-static-distribution", "id": 7}],
        )
        body = render([failed, job("CI Gate")])
        self.assertIn("web-static-distribution", body)
        self.assertNotIn("web-release-confidence", body)

    def test_ios_simulator_packet_failure_links_only_available_evidence(self):
        failed = job(
            name="Native Tests (Apple)",
            step="Create and verify iOS simulator evidence",
            artifacts=[
                {"name": "ios-host-build", "id": 10},
                {"name": "native-test-reports", "id": 11},
            ],
        )
        body = render([failed, job("CI Gate")])
        self.assertIn("make ios-simulator-evidence", body)
        self.assertIn("ios-host-build", body)
        self.assertIn("native-test-reports", body)
        self.assertNotIn("ios-simulator-confidence", body)

    def test_standalone_gate_failure_is_not_hidden(self):
        body = render([job("CI Gate", "Set up job")])
        self.assertIn("### CI Gate", body)
        self.assertNotIn("also failed", body)

    def test_unknown_setup_failure_does_not_invent_a_test_command(self):
        body = render([job(step="Set up JDK 23")])
        self.assertIn("Set up JDK 23", body)
        self.assertNotIn("make test", body)
        self.assertNotIn("No failed testcase", body)
        self.assertIn("https://github.test/job/1", body)

    def test_no_xml_is_not_a_claim_that_compilation_failed(self):
        body = render([job()])
        self.assertIn("No failed testcase was found", body)
        self.assertIn("missing XML alone does not establish the cause", body)
        self.assertNotIn("build likely failed", body)

    def test_expired_artifact_is_not_linked(self):
        body = render([job(artifacts=[{"name": "unit-test-reports", "id": 1, "expired": True}])])
        self.assertNotIn("unit-test-reports", body)
        self.assertIn("Open failing job", body)

    def test_carried_forward_failure_has_provenance_not_fresh_xml_claims(self):
        body = render([job(carried_forward=True, run_attempt=1)], run_attempt=2)
        self.assertIn("Unresolved result from attempt 1", body)
        self.assertNotIn("No failed testcase", body)

    def test_exact_test_identifiers_are_bounded(self):
        failures = [dict(module=":example", classname="ExampleTest", name=f"fails{i}", kind="failure", detail="expected 1", location="Example.kt:2") for i in range(10)]
        body = render([job(diagnostics={"Run Unit Tests": {"failures": failures}})])
        self.assertIn("ExampleTest#fails0", body)
        self.assertIn("Example.kt:2", body)
        self.assertIn("2 more failures", body)
        self.assertNotIn("ExampleTest#fails9", body)

    def test_late_evidence_failure_is_honest(self):
        body = render([job(diagnostics={"Run Unit Tests": {"unavailable": True, "unreadable": True}})])
        self.assertIn("could not be parsed", body)
        self.assertIn("diagnostic evidence is unavailable", body)
        self.assertNotIn("complete logs", body)

    def test_log_excerpt_prefers_coverage_or_gradle_reason(self):
        self.assertEqual("Line coverage 48.5% is below the floor 52.5%.", MODULE.error_excerpt(
            "2026-09-17T19:32:37Z ❌ Line coverage 48.5% is below the floor 52.5%.\n##[error]Process completed with exit code 2."))
        excerpt = MODULE.error_excerpt("* What went wrong:\nExecution failed for task ':example:compile'.\n> Unresolved reference: foo\n\n* Try:\n--stacktrace")
        self.assertIn("Unresolved reference", excerpt)
        self.assertNotIn("--stacktrace", excerpt)

    def test_maven_rate_limit_after_long_gradle_context(self):
        log = ("* What went wrong:\n" + "Required by project ':app'\n" * 10
               + "2026-12-12T12:15:38Z   > Could not GET 'https://repo.maven.apache.org/maven2/plugin.pom'.\n"
               + "2026-12-12T12:15:39Z      > Received status code 429 from server: Too Many Requests")
        excerpt = MODULE.error_excerpt(log)
        for step in ("Run Android Lint", "Run Unit Tests", "Run instrumented tests on the managed devices"):
            failed = job(step=step, diagnostics={step: {"error": excerpt}})
            body = render([failed])
            self.assertIn("Maven Central", body)
            self.assertIn("HTTP 429", body)
            self.assertIn("retrying the affected job once", body)
            self.assertNotIn("retrying the affected job once", render([failed], run_attempt=2))
            self.assertNotIn("Reproduce", body)
            self.assertNotIn("No failed testcase", body)
        for other in (log.replace("apache.org/", "apache.org.example/"), log.replace("429", "503"),
                      log + "\nDependency verification failed for configuration ':app'"):
            self.assertNotEqual(excerpt, MODULE.error_excerpt(other))

    def test_spotless_hint_command_is_not_a_verification_failure(self):
        log = ("> Could not GET 'https://repo.maven.apache.org/maven2/plugin.pom'.\n"
               "> Received status code 429 from server: Too Many Requests\n"
               '##[group]Run if grep -Fq "Dependency verification failed" "$log"; then\n'
               'if grep -Fq "Dependency verification failed" "$log"; then\n')
        error = MODULE.error_excerpt(log)
        body = render([job("Repository Checks", "Run Spotless Check",
                           diagnostics={"Run Spotless Check": {"error": error}})])
        self.assertIn("HTTP 429", body)
        self.assertNotIn("make format", body)
        self.assertNotIn("failed verification", body)
        self.assertIn("Dependency verification failed", MODULE.error_excerpt(
            log + "> Dependency verification failed for configuration ':app'"))

    def test_rate_limit_does_not_hide_failed_tests(self):
        failure = dict(module=":example", classname="ExampleTest", name="fails", kind="failure",
                       detail="expected 1", location="Example.kt:2")
        body = render([job(diagnostics={"Run Unit Tests": {
            "error": MODULE.MAVEN_RATE_LIMIT, "failures": [failure]}})])
        self.assertIn("ExampleTest", body)
        self.assertIn("make test", body)
        self.assertNotIn("retrying the affected job once", body)

    def test_cancelled_job_with_no_steps_does_not_infer_a_cause(self):
        failed = job(name="Native Tests (Apple)", conclusion="cancelled")
        failed["steps"] = []
        body = render([failed, job("CI Gate")])
        self.assertIn("GitHub recorded no steps", body)
        self.assertIn(failed["html_url"], body)
        self.assertNotIn("Failed step", body)
        self.assertNotIn("GitHub recorded no steps", render([job(conclusion="cancelled")]))

    def test_skiko_lookup_after_long_gradle_context_gets_dependency_guidance(self):
        skiko = "Cannot determine the version of Skiko for Compose '1.12.2'"
        log = "* What went wrong:\n" + "Required by project ':app'\n" * 10 + f"> {skiko}\n"
        excerpt = MODULE.error_excerpt(log)
        self.assertEqual(skiko, excerpt)
        body = render([job(diagnostics={"Run Unit Tests": {"error": excerpt}})])
        self.assertIn(skiko, body)
        self.assertIn("Retry the failed job once", body)
        self.assertNotIn("No failed testcase", body)

        verification = "Dependency verification failed for configuration ':app:debugRuntimeClasspath'"
        excerpt_with_verification = MODULE.error_excerpt(log + verification)
        body = render([job(diagnostics={"Run Unit Tests": {"error": excerpt_with_verification}})])
        self.assertEqual(verification, excerpt_with_verification)
        self.assertNotIn("Retry the failed job once", body)

    def test_detekt_finding_is_shown_instead_of_gradle_boilerplate(self):
        finding = (
            "/home/runner/work/BillionBeers/BillionBeers/app/src/main/java/"
            "com/simtop/billionbeers/presentation/AppNavigation.kt:51:5: "
            "The function AppNavigation appears to be too complex based on Cyclomatic Complexity "
            "(complexity: 18). Defined complexity threshold for methods is set to '15' "
            "[CyclomaticComplexMethod]"
        )
        log = (
            f"2026-10-04T10:02:49.000Z \x1b[31m{finding}\x1b[0m\n"
            "2026-10-04T10:02:49.010Z complexity - 20min debt\n"
            "2026-10-04T10:02:49.020Z * What went wrong:\n"
            "2026-10-04T10:02:49.030Z Execution failed for task ':app:detekt'.\n"
            "2026-10-04T10:02:49.040Z > Analysis failed with 1 weighted issues.\n"
            "2026-10-04T10:02:49.050Z Deprecated Gradle features were used in this build, "
            "making it incompatible with Gradle 10.\n"
            "2026-10-04T10:02:49.060Z * Try:\n"
            "2026-10-04T10:02:49.070Z ##[error]Process completed with exit code 1."
        )
        excerpt = MODULE.error_excerpt(log)
        self.assertEqual(finding, excerpt)
        body = render([job(name="Static Analysis (Detekt)", step="Run Detekt",
                           diagnostics={"Run Detekt": {"error": excerpt}})])
        self.assertIn(finding, body)
        self.assertIn("make lint", body)
        self.assertNotIn("Execution failed for task", body)
        self.assertNotIn("Deprecated Gradle", body)
        self.assertNotIn("\x1b", body)

    def test_detekt_excerpt_uses_first_finding_and_is_bounded(self):
        first = "build.gradle.kts:12:3: " + "detail " * 150 + "[SomeRule]"
        second = "Other.kt:2:1: Another finding [SomeRule]"
        self.assertEqual(first[:700], MODULE.error_excerpt(first + "\n" + second))

    def test_detekt_without_source_finding_keeps_gradle_fallback(self):
        excerpt = MODULE.error_excerpt(
            "* What went wrong:\nExecution failed for task ':app:detekt'.\n"
            "> Analysis failed with 1 weighted issues.\n* Try:\n--stacktrace")
        self.assertIn("Analysis failed with 1 weighted issues.", excerpt)
        self.assertNotIn("--stacktrace", excerpt)

    def test_pending_and_incomplete_are_not_success(self):
        for extra in ({}, {"incomplete": True}):
            body = render(status="in_progress", **extra)
            self.assertIn("CI running", body)
            self.assertNotIn("CI passed", body)

    def test_job_names_cannot_inject_markdown_html_or_mentions(self):
        body = render([job(name="<img>\n@someone")])
        self.assertIn("&lt;img&gt;", body)
        self.assertNotIn("@someone", body)

    def test_terminal_command_runs_only_with_live_branch_head_and_attempt(self):
        failed = job(run_attempt=1, diagnostics={"Run Unit Tests": {"error": MODULE.MAVEN_RATE_LIMIT}})
        sha = "a" * 40
        options = dict(id=1, local_pr=7, head_sha=sha, head_branch="feature/one", status="completed",
                       run_attempt=1, conclusion="failure")
        body = render([failed], **options)
        command = body.split("```sh\n")[1].split("```")[0]
        # Exercise the pasted shell with a stub only. No live calls, credentials or writes.
        stub = """
gh() {
  case "$1 $2" in
    "api repos/owner/repo/pulls/7") echo "$PR" ;;
    "api repos/owner/repo/actions/runs/1") echo "$ATTEMPT" ;;
    *) echo "$@" ;;
  esac
}
"""
        current = f"open master owner/repo feature/one {sha}"
        for state, attempt, allowed in ((current, "completed 1", True), (current, "completed 2", False),
                                        (current, "in_progress 1", False), ("", "", False),
                                        (current.replace(sha, "b" * 40), "completed 1", False),
                                        (current.replace("open", "closed"), "completed 1", False)):
            result = subprocess.run(["sh", "-c", stub + command], env={"PR": state, "ATTEMPT": attempt},
                                    text=True, capture_output=True)
            self.assertEqual(allowed, result.returncode == 0)
            self.assertEqual("run rerun 1 --failed --repo owner/repo" if allowed else "", result.stdout.strip())
        for change in ({"head_branch": "feat/$(id)"}, {"head_branch": "master"}, {"head_branch": "--ref"},
                       {"local_pr": None}, {"incomplete": True}, {"head_sha": "abc"},
                       {"status": "in_progress"}, {"run_attempt": 2}):
            self.assertNotIn("From your terminal", render([failed], **(options | change)))

    def test_guidance_for_reviewed_workflows_and_blocked_automatic_updates(self):
        sha = "a" * 40
        options = dict(id=1, local_pr=7, head_sha=sha, head_branch="dependabot/gradle/one", status="completed",
                       run_attempt=1, conclusion="failure")
        prep = dict(status="completed", conclusion="failure", head_sha=sha)
        body = render(**options, preparation=prep | {"category": "missing_authoritative_result"})
        self.assertIn("gh workflow run regen-verification-metadata.yml --ref dependabot/gradle/one -f mode=write", body)
        body = render(**options, preparation=prep | {"category": "coordinate_change"})
        self.assertIn("gh run list --workflow dependency-graph-review.yml", body)
        self.assertNotIn("approve_graph=true", body)
        for category in ("checksum_mismatch", "verification_policy_change", "evidence_unavailable",
                         "manual_investigation_required", "operational_termination"):
            body = render(**options, preparation=prep | {"category": category})
            self.assertNotIn("From your terminal", body)
        error = job(run_attempt=1, diagnostics={"Run Unit Tests": {"error": "assertion failed", "category": "build_test_or_policy_failure"}})
        self.assertNotIn("From your terminal", render([error], **options))
        body = render([error], **options, mergeable_state="behind", auto_merge=True)
        self.assertIn(f"update-ready-prs.yml --ref master -f pr_number=7 -f expected_head={sha}", body)
        self.assertNotIn("run rerun", body)
        unsafe = job(run_attempt=1, diagnostics={"Run Unit Tests": {"category": "checksum_mismatch"}})
        body = render([unsafe], **options, mergeable_state="behind", auto_merge=True)
        self.assertNotIn("From your terminal", body)
        mac = {"id": 29, "name": "Native Tests (Apple)", "conclusion": "cancelled", "steps": [], "run_attempt": 1}
        self.assertIn("gh run rerun 1 --job 29", render([mac], **options))
        self.assertNotIn("gh run rerun", render([mac, error], **options))
        mac["runner_id"] = 0
        body = render([mac], **options)
        self.assertIn("manual on Dependabot branches", body)
        self.assertNotIn("waits five minutes", body)
        self.assertIn("gh run rerun 1 --job 29", body)
        self.assertIn("waits five minutes", render([mac], **(options | {"head_branch": "feature/one"})))
        options["run_attempt"] = 2
        mac.update(run_attempt=2, id=35)
        body = render([mac], **options)
        self.assertIn("no further automatic retry", body)
        self.assertIn("retired runner image", body)
        self.assertIn("gh run rerun 1 --job 35", body)
        self.assertNotIn("gh run rerun", render([dict(mac, carried_forward=True)], **options))
        self.assertNotIn("gh run rerun", render([dict(mac, runner_id=9)], **options))



if __name__ == "__main__":
    unittest.main()
