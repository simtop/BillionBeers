#!/usr/bin/env python3
"""Tests for the non-vacuous test-lane report guard."""

import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location(
    "validate_test_lane_reports", ROOT / ".github/scripts/validate-test-lane-reports.py"
)
MODULE = importlib.util.module_from_spec(SPEC)
assert SPEC.loader
SPEC.loader.exec_module(MODULE)


class ValidateTestLaneReportsTest(unittest.TestCase):
    def test_desktop_and_web_require_their_own_executed_reports(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            app = root / "app/build/test-results/testDebugUnitTest/TEST-app.xml"
            app.parent.mkdir(parents=True)
            app.write_text('<testsuite tests="1" skipped="0"/>')
            for lane, path in (
                ("desktop", "desktop-app/build/test-results/test/TEST-desktop.xml"),
                ("web", "web-app/build/test-results/wasmJsBrowserTest/TEST-web.xml"),
            ):
                self.assertTrue(MODULE.validate(root, lane))
                report = root / path
                report.parent.mkdir(parents=True)
                report.write_text('<testsuite tests="1" skipped="1"/>')
                self.assertTrue(MODULE.validate(root, lane))
                report.write_text('<testsuite tests="1" skipped="0"/>')
                self.assertEqual([], MODULE.validate(root, lane))
                report.write_text('<testsuite tests="1" failures="1"/>')
                self.assertTrue(any("failures=1" in error for error in MODULE.validate(root, lane)))

    def test_unit_owners_need_their_own_executed_suite(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            tasks = [":shared:sample:jvmTest", ":shared:sample:testAndroidHostTest",
                     ":shared:sample:wasmJsBrowserTest", ":desktop-app:test",
                     ":shots:testDebugUnitTest", ":empty:test", ":konsist:test"]
            graph = {"nodes": [{"path": name, "relativeDirectory": name[1:].replace(":", "/")}
                               for name in (":shared:sample", ":desktop-app", ":shots", ":empty", ":konsist")],
                     "verificationTasks": {"unit": tasks}}
            for source in ("shared/sample/src/commonTest/Example.kt", "desktop-app/src/test/Example.kt"):
                path = root / source
                path.parent.mkdir(parents=True)
                path.touch()

            def errors():
                return MODULE.validate_units(root, root, graph, [":desktop-app", ":empty"])

            def write(module, task, xml='<testsuite tests="1"/>'):
                report = root / module / "build/test-results" / task / "TEST-example.xml"
                report.parent.mkdir(parents=True, exist_ok=True)
                report.write_text(xml)

            write("desktop-app", "test")
            write("build-logic/convention", "test")
            self.assertEqual(3, len(errors()))
            for task in ("jvmTest", "testAndroidHostTest", "wasmJsBrowserTest"):
                write("shared/sample", task)
            self.assertEqual([], errors())
            for xml in ('<testsuite tests="1" skipped="1"/>', '<testsuite>', '<testsuite tests="1" failures="1"/>'):
                write("shared/sample", "jvmTest", xml)
                self.assertIn(":shared:sample:jvmTest", errors()[0])

    def test_requires_executed_unit_tests(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = root / "app/build/test-results/testDebugUnitTest/TEST-app.xml"
            report.parent.mkdir(parents=True)
            report.write_text('<testsuite tests="1" skipped="0"/>')
            self.assertEqual([], MODULE.validate(root, "unit"))

            report.write_text('<testsuite tests="1" skipped="1"/>')
            self.assertTrue(
                any("no executed tests" in error for error in MODULE.validate(root, "unit"))
            )

    def test_requires_managed_device_reports(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = (
                root
                / "app/build/outputs/androidTest-results/managedDevice/debug/atdApi35/TEST-app.xml"
            )
            report.parent.mkdir(parents=True)
            test_id = "com.simtop.billionbeers.MainActivityComposeTest.expandedListDetailKeepsTheListVisibleAfterSelection"
            report.write_text(
                '<testsuite tests="2" skipped="0">'
                '<testcase classname="com.simtop.billionbeers.MainActivityComposeTest" '
                'name="expandedListDetailKeepsTheListVisibleAfterSelection"/>'
                "</testsuite>"
            )
            self.assertEqual([], MODULE.validate(root, "managed-device", test_id))
            report.write_text(
                '<testsuite tests="2" skipped="1">'
                '<testcase classname="com.simtop.billionbeers.MainActivityComposeTest" '
                'name="expandedListDetailKeepsTheListVisibleAfterSelection"><skipped/></testcase>'
                "</testsuite>"
            )
            self.assertTrue(
                any(
                    "required test did not execute" in error
                    for error in MODULE.validate(root, "managed-device", test_id)
                )
            )

    def test_rejects_missing_and_malformed_reports(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            self.assertTrue(MODULE.validate(root, "unit"))
            report = root / "app/build/test-results/testDebugUnitTest/TEST-app.xml"
            report.parent.mkdir(parents=True)
            report.write_text("<testsuite>")
            self.assertTrue(
                any("malformed XML" in error for error in MODULE.validate(root, "unit"))
            )


if __name__ == "__main__":
    unittest.main()
