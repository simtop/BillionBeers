#!/usr/bin/env python3
"""Regression tests for the Gradle warning checker entry point."""

from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CHECKER = ROOT / "scripts" / "check-gradle-warnings.sh"
BASH = shutil.which("bash")


class CheckGradleWarningsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.directory = Path(self.temp.name)
        bin_directory = self.directory / "bin"
        bin_directory.mkdir()
        (bin_directory / "python3").symlink_to(sys.executable)
        dirname = shutil.which("dirname")
        assert dirname is not None, "dirname is required to exercise the shell entry point"
        (bin_directory / "dirname").symlink_to(dirname)
        self.env = {"PATH": str(bin_directory), "LC_ALL": "C.UTF-8"}

    def tearDown(self) -> None:
        self.temp.cleanup()

    def run_checker(self, path: Path) -> subprocess.CompletedProcess[str]:
        assert BASH is not None, "bash is required to exercise the shell entry point"
        return subprocess.run(
            [BASH, str(CHECKER), str(path)],
            cwd=ROOT,
            env=self.env,
            text=True,
            capture_output=True,
            check=False,
        )

    def write_log(self, text: str) -> Path:
        path = self.directory / "gradle.log"
        path.write_text(text, encoding="utf-8")
        return path

    def test_empty_and_blank_logs_fail_without_claiming_success(self) -> None:
        for content in ("", "  \t\r\n\n"):
            with self.subTest(content=content):
                result = self.run_checker(self.write_log(content))
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("no non-blank Gradle output", result.stdout)
                self.assertNotIn("No Gradle deprecation warnings", result.stdout)

    def test_clean_log_is_accepted(self) -> None:
        result = self.run_checker(self.write_log("\nBUILD SUCCESSFUL\n"))
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("No Gradle deprecation warnings", result.stdout)

    def test_documented_upstream_warnings_are_accepted(self) -> None:
        log = "\n".join(
            (
                "The Configuration.setVisible(boolean) method has been deprecated.",
                "The ReportingExtension.file(String) method has been deprecated.",
                "Using a Project object as a dependency notation has been deprecated.",
                "Using the enum type KotlinNativeBundleArtifactsTypes as an attribute value type has been deprecated.",
                "Using type 'org.jetbrains.compose.reload.gradle.HotReloadUsageType' as a value type has been deprecated.",
            )
        )
        result = self.run_checker(self.write_log(log))
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Only the documented upstream Gradle warnings", result.stdout)

    def test_unknown_warning_in_mixed_log_fails_with_line_number_and_text(self) -> None:
        log = "BUILD SUCCESSFUL\nThe ReportingExtension.file(String) method has been deprecated.\nNew plugin API has been deprecated."
        result = self.run_checker(self.write_log(log))
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("3:New plugin API has been deprecated.", result.stdout)

    def test_unknown_warning_fails_when_ripgrep_is_absent(self) -> None:
        result = self.run_checker(self.write_log("Unknown plugin API has been deprecated.\n"))
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("1:Unknown plugin API has been deprecated.", result.stdout)

    def test_stacktrace_hint_is_not_a_warning_header(self) -> None:
        result = self.run_checker(self.write_log("(Run with --stacktrace to get the full stack trace of this deprecation warning.)\n"))
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_missing_and_non_file_logs_fail(self) -> None:
        missing = self.run_checker(self.directory / "missing.log")
        non_file = self.run_checker(self.directory)
        for result in (missing, non_file):
            self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
            self.assertIn("does not exist or is not a file", result.stdout)

    def test_unreadable_text_fails_clearly(self) -> None:
        malformed = self.directory / "malformed.log"
        malformed.write_bytes(b"\xff\xfe\xfa")
        result = self.run_checker(malformed)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("Could not read Gradle warning log", result.stdout)


if __name__ == "__main__":
    unittest.main()
