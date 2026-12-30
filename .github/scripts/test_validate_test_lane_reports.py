#!/usr/bin/env python3
"""Tests for the non-vacuous test-lane report guard."""

import importlib.util
from pathlib import Path
import subprocess
import sys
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
    def test_partial_skips_are_permitted_on_phone(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = root / "build/outputs/androidTest-results/managedDevice/debug/atdApi35/TEST.xml"
            report.parent.mkdir(parents=True)
            report.write_text('<testsuite tests="2" skipped="1"/>')
            self.assertEqual([], MODULE.validate(root, "phone-debug"))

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
            problems = errors()
            self.assertEqual(5, len(problems))
            for plugin in ("foundation", "foundation-kmp"):
                self.assertTrue(any(f":build-logic:{plugin}:test" in error for error in problems))
                write(f"build-logic/{plugin}", "test")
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

    def test_device_reports_are_scoped_by_owner_variant_and_device(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def write(module, variant, device):
                report = root / module / "build/outputs/androidTest-results/managedDevice" / variant / device / "TEST.xml"
                report.parent.mkdir(parents=True, exist_ok=True)
                report.write_text('<testsuite tests="1"><testcase classname="App" name="journey"/></testsuite>')

            write("app", "debug", "pixelTabletApi35")
            write("app", "releasesmoke", "atdApi35")
            self.assertTrue(MODULE.validate(root / "app", "phone-debug"))
            self.assertEqual([], MODULE.validate(root, "tablet", "App.journey"))
            self.assertTrue(MODULE.validate(root, "tablet", "App.absent"))
            write("app", "debug", "atdApi35")
            self.assertEqual([], MODULE.validate(root / "app", "phone-debug"))
            self.assertTrue(MODULE.validate(root / "feature/search", "phone-debug"))
            write("database", "androidmain", "atdApi35")
            self.assertEqual([], MODULE.validate(root / "database", "phone-kmp"))

    def test_phone_gate_requires_every_scheduled_owner_before_repeats(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            script = Path(__file__).with_name("verify-phone-reports.py").resolve()
            graph = root / "build/reports/module-graph/modules.json"
            graph.parent.mkdir(parents=True)
            graph.write_text('{"nodes":[{"path":":app","relativeDirectory":"app"},'
                             '{"path":":db","relativeDirectory":"db"}],'
                             '"verificationTasks":{"instrumented":'
                             '[":app:ciGroupDebugAndroidTest",":db:ciGroupAndroidDeviceTest"]}}')

            def check():
                return subprocess.run([sys.executable, str(script)], cwd=root, capture_output=True, text=True)

            for owner, variant in (("app", "debug"), ("db", "androidmain")):
                missing = check()
                self.assertNotEqual(0, missing.returncode)
                self.assertIn(f":{owner}:ciGroup", missing.stderr)
                path = root / owner / "build/outputs/androidTest-results/managedDevice" / variant / "atdApi35"
                path.mkdir(parents=True)
                (path / "TEST.xml").write_text('<testsuite tests="1"/>')
            self.assertEqual(0, check().returncode)

        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        self.assertLess(workflow.index("verify-phone-reports.py"), workflow.index("name: initial-phone-reports"))
        self.assertLess(workflow.index("name: initial-phone-reports"), workflow.index("id: repeat_instrumented_tests"))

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
