import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

SCRIPTS = Path(__file__).parent
RATE = """> Could not GET 'https://repo.maven.apache.org/maven2/example.jar'.
> Received status code 429 from server: Too Many Requests"""


class StepSummaryTest(unittest.TestCase):
    def execute(self, command, status):
        with tempfile.TemporaryDirectory() as root:
            script = Path(root, "action script")
            script.write_text(command)
            summary = Path(root, "summary")
            summary.touch()
            env = dict(os.environ, RUNNER_TEMP=root, GITHUB_STEP_SUMMARY=str(summary),
                       CI_STEP_NAME="Run Unit Tests", CI_CHECK_ID="42",
                       GITHUB_SERVER_URL="https://github.com", GITHUB_REPOSITORY="owner/repo",
                       GITHUB_RUN_ID="123")
            result = subprocess.run(["bash", str(SCRIPTS / "ci-step.sh"), str(script)],
                                    env=env, text=True, capture_output=True)
            self.assertEqual(status, result.returncode, result.stderr)
            self.assertEqual({script, summary}, set(Path(root).iterdir()))
            return summary.read_text(), result.stdout

    def test_failure_retains_the_exit_code_and_links_the_job_without_copying_logs(self):
        body, output = self.execute(f'echo "{RATE}" >&2; echo private-text; exit 17', 17)
        self.assertIn("HTTP 429", body)
        self.assertIn("Run Unit Tests", body)
        self.assertIn("https://github.com/owner/repo/actions/runs/123/job/42", body)
        self.assertIn("private-text", output)
        self.assertNotIn("private-text", body)

    def test_verification_takes_priority(self):
        body, _ = self.execute(f'echo "{RATE}"; echo "> Dependency verification failed"; false', 1)
        self.assertIn("verification failed", body)
        self.assertNotIn("429", body)

    def test_assertions_stay_visible_alongside_rate_limiting(self):
        body, _ = self.execute(f'echo "{RATE}"; echo "java.lang.AssertionError: test"; false', 1)
        self.assertIn("assertion", body)
        self.assertIn("429", body)

    def test_success_and_pipeline_failure(self):
        self.assertEqual(("", "ok\n"), self.execute("echo ok", 0))
        body, output = self.execute("false | cat\necho unreachable", 1)
        self.assertIn("Run Unit Tests", body)
        self.assertNotIn("unreachable", output)

    def test_workflow_labels_match_the_actual_steps(self):
        workflow = (SCRIPTS.parent / "workflows/ci.yml").read_text()
        steps = workflow.split("      - name: ")[1:]
        wrapped = [step for step in steps if "shell: bash .github/scripts/ci-step.sh {0}" in step]
        self.assertTrue(wrapped)
        for step in steps:
            if "run-timed-command.sh" in step or re.search(r"run: make (?:android-lint|lint|dependency-guard)\n", step):
                self.assertIn(step, wrapped)
        for step in wrapped:
            self.assertIn("CI_STEP_NAME: " + step.splitlines()[0] + "\n", step)
            self.assertIn("CI_CHECK_ID: ${{ job.check_run_id }}", step)
