#!/usr/bin/env python3
"""Tests the screenshot recorder's Gradle arguments without running Gradle."""

from __future__ import annotations

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("record-screenshots.sh")


class RecordScreenshotsTest(unittest.TestCase):
    def run_recorder(
        self,
        environment: dict[str, str],
    ) -> tuple[subprocess.CompletedProcess, list[str]]:
        with tempfile.TemporaryDirectory() as temporary_directory:
            root = Path(temporary_directory)
            wrapper = root / "gradlew"
            wrapper.write_text(
                '#!/usr/bin/env bash\nprintf "%s\\n" "$@" > "$RECORDED_ARGUMENTS"\n',
                encoding="utf-8",
            )
            wrapper.chmod(0o755)
            arguments_file = root / "arguments.txt"
            env = os.environ.copy()
            env.pop("DEPENDENCY_VERIFICATION", None)
            env.update(environment)
            env["RECORDED_ARGUMENTS"] = str(arguments_file)
            result = subprocess.run(
                ["bash", str(SCRIPT)], cwd=root, env=env,
                capture_output=True, check=False, text=True,
            )
            arguments = (
                arguments_file.read_text(encoding="utf-8").splitlines()
                if arguments_file.exists()
                else []
            )
            return result, arguments

    def test_strict_verification_is_the_default(self) -> None:
        result, arguments = self.run_recorder({"MODULES": ":feature:beerbrowse :feature:savedfilters"})
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                ":feature:beerbrowse:recordPaparazziDebug",
                ":feature:savedfilters:recordPaparazziDebug",
            ],
            arguments,
        )

    def test_off_mode_is_explicit_and_appended_once(self) -> None:
        result, arguments = self.run_recorder({
            "MODULES": ":feature:beerbrowse :feature:savedfilters",
            "DEPENDENCY_VERIFICATION": "off",
        })
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                ":feature:beerbrowse:recordPaparazziDebug",
                ":feature:savedfilters:recordPaparazziDebug",
                "--dependency-verification",
                "off",
            ],
            arguments,
        )

    def test_invalid_mode_fails_before_invoking_gradle(self) -> None:
        result, arguments = self.run_recorder({
            "MODULES": ":feature:beerbrowse",
            "DEPENDENCY_VERIFICATION": "lenient",
        })
        self.assertEqual(2, result.returncode)
        self.assertIn("invalid dependency verification mode", result.stderr)
        self.assertEqual([], arguments)

    def test_record_all_keeps_clean_task_and_explicit_mode(self) -> None:
        result, arguments = self.run_recorder({
            "RECORD_ALL": "true", "USE_CLEAN": "true", "DEPENDENCY_VERIFICATION": "off",
        })
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            ["cleanRecordPaparazziDebug", "--dependency-verification", "off"], arguments,
        )


if __name__ == "__main__":
    unittest.main()
