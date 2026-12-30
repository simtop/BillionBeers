#!/usr/bin/env python3
from __future__ import annotations

import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("validate_native_test_reports", ROOT / ".github/scripts/validate-native-test-reports.py")
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader
SPEC.loader.exec_module(MODULE)


class ValidateNativeTestReportsTest(unittest.TestCase):
    def write_reports(self, root: Path, xml_by_module: dict[str, str]) -> None:
        for module, xml in xml_by_module.items():
            path = root / module / "build/test-results/iosSimulatorArm64Test/TEST-report.xml"
            path.parent.mkdir(parents=True)
            path.write_text(xml)

    def test_partial_skips_are_rejected_on_native(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            xml = '<testsuite tests="2" skipped="1"/>'
            self.write_reports(root, {module: xml for module in MODULE.REQUIRED_MODULES})
            errors = MODULE.validate(root)
            for module in MODULE.REQUIRED_MODULES:
                self.assertTrue(any(module in error and "skipped" in error for error in errors))

    def test_requires_complete_nonempty_successful_reports(self) -> None:
        xml = '<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="ok"/></testsuite>'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.write_reports(root, {module: xml for module in MODULE.REQUIRED_MODULES})
            self.assertEqual(MODULE.validate(root), [])

    def test_rejects_missing_zero_skipped_malformed_and_failed_reports(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.write_reports(root, {
                "core-common": '<testsuite tests="0" failures="0" errors="0" skipped="0"/>',
                "beer-network": '<testsuite tests="1" failures="0" errors="0" skipped="1"/>',
                "beer-database": '<testsuite>',
            })
            errors = MODULE.validate(root)
            self.assertTrue(any("core-common" in error and "zero" in error for error in errors))
            self.assertTrue(any("beer-network" in error and "skipped" in error for error in errors))
            self.assertTrue(any("beer-database" in error and "malformed" in error for error in errors))

    def test_requires_reports_for_each_module_with_common_test_sources(self) -> None:
        xml = '<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="ok"/></testsuite>'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.write_reports(root, {module: xml for module in MODULE.REQUIRED_MODULES})
            source = root / "shared" / "sample" / "src" / "commonTest" / "kotlin" / "SampleTest.kt"
            source.parent.mkdir(parents=True)
            source.write_text("class SampleTest")

            errors = MODULE.validate(root)
            self.assertTrue(any("shared/sample" in error and "no JUnit reports" in error for error in errors))

            self.write_reports(root, {"shared/sample": xml})
            self.assertEqual(MODULE.validate(root), [])

    def test_requires_reports_for_ios_specific_test_sources(self) -> None:
        xml = '<testsuite tests="1" failures="0" errors="0" skipped="0"/>'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.write_reports(root, {module: xml for module in MODULE.REQUIRED_MODULES})
            for source_set in ("iosTest", "iosSimulatorArm64Test"):
                source = root / source_set / "src" / source_set / "kotlin" / "SampleTest.kt"
                source.parent.mkdir(parents=True)
                source.write_text("class SampleTest")
                self.assertTrue(any(source_set in error for error in MODULE.validate(root)))
                self.write_reports(root, {source_set: xml})
                self.assertEqual([], MODULE.validate(root))


if __name__ == "__main__":
    unittest.main()
