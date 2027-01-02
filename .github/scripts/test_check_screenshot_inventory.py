#!/usr/bin/env python3
import json
import os
import shlex
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("check-screenshot-inventory.py")
PACKAGE = "com.simtop.billionbeers.screenshot"


class ScreenshotInventoryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.inventory = self.root / "inventory"
        self.inventory.mkdir()
        marker = self.inventory / ".started"
        marker.touch()
        os.utime(marker, (10, 10))
        self.module = self.root / "feature/example"
        self.catalog = self.root / "catalog"
        for directory, namespace in [(self.module, "module"), (self.catalog, "catalog")]:
            directory.mkdir(parents=True)
            (directory / "build.gradle.kts").write_text(
                'plugins { id("billionbeers.android.screenshot") }\n'
                f'android {{ namespace = "{namespace}" }}'
            )
        self.report = self.previews("PreviewA", "PreviewB")
        self.manual = self.write_report(self.catalog, "SimpleScreenshotTest", ["simple_text_screenshot"])
        self.baseline = self.root / "baseline.tsv"
        (self.inventory / "module.tsv").write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n"
            "module\tPreviewB\tDARK\t1.0\ten\tLTR\tcompact\tPreviewB\tgroup\tdevice\n",
            encoding="utf-8",
        )
        self.baseline.write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n"
            "module\tPreviewB\tDARK\t1.0\ten\tLTR\tcompact\tPreviewB\tgroup\tdevice\n",
            encoding="utf-8",
        )

    def write_report(self, module, runner, names, outcome=""):
        results = module / "build/test-results/testDebugUnitTest"
        results.mkdir(parents=True, exist_ok=True)
        classname = f"{PACKAGE}.{runner}"
        report = results / f"TEST-{classname}.xml"
        cases = "".join(
            f'<testcase classname="{classname}" name="{name}">{outcome}</testcase>'
            for name in names
        )
        report.write_text(f"<testsuite>{cases}</testsuite>", encoding="utf-8")
        return report

    def previews(self, *names, outcome=""):
        return self.write_report(self.module, "ModuleScreenshotTest", [f"snapshot[{n}]" for n in names], outcome)

    def tearDown(self):
        self.temp.cleanup()

    def run_checker(self, *extra, env=None):
        return subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                str(self.inventory),
                str(self.baseline),
                "--root",
                str(self.root),
                *extra,
            ],
            check=False,
            env=env,
            capture_output=True,
            text=True,
        )

    def run_focus(self, case="PreviewA", outcome="pass"):
        images = self.module / "src/test/snapshots/images"
        images.mkdir(parents=True, exist_ok=True)
        golden = images / f"{PACKAGE}_ModuleScreenshotTest_snapshot[PreviewA]_previewa.png"
        golden.write_bytes(b"\x89PNG\r\n\x1a\nreference")
        runner = self.root / "runner.py"
        runner.write_text(
            """
import os, shutil, sys
from pathlib import Path
assert sys.argv[1:4] == [":feature:example:verifyPaparazziDebug", "--tests",
                       "com.simtop.billionbeers.screenshot.ModuleScreenshotTest"]
assert "-Pbillionbeers.screenshot.focus=true" in sys.argv
assert os.environ["BB_FOCUS_CASE"] == "PreviewA"
folder = Path(os.environ["BB_FOCUS_OUTPUT"])
shutil.copyfile("baseline.tsv", folder / "module.tsv")
outcome = os.environ["OUTCOME"]
if outcome != "missing":
    (folder / "actual.png").write_bytes(bytes.fromhex("89504e470d0a1a0a0000000d49484452000003e800000271"))
request = {"preset": "-1 -1", "exact": "800 360", "partial": "800 -1"}.get(outcome, "800 640")
if outcome != "missing-viewport":
    policy = "exact" if outcome == "exact" else "preset"
    (folder / "viewport.tsv").write_text((request + " 0 1600 0 720 2.0 1.5 light fr ltr " + policy).replace(" ", "\\t"))
for report in Path("feature/example/build/test-results/testDebugUnitTest").glob("TEST-*.xml"):
    report.touch()
if outcome == "failure":
    delta = Path("feature/example/build/paparazzi/failures/debug")
    delta.mkdir(parents=True)
    name = next(Path("feature/example/src/test/snapshots/images").glob("*.png")).name
    (delta / ("delta-" + name)).write_bytes(b"delta")
    sys.exit(1)
""", encoding="utf-8",
        )
        return self.run_checker(
            "--module", ":feature:example", "--focus", case,
            env=dict(os.environ, GRADLE_RUNNER=shlex.join([sys.executable, str(runner)]), OUTCOME=outcome),
        )

    def test_focus_requires_one_result_and_never_uses_an_old_image(self):
        self.previews("PreviewA")
        result = self.run_focus()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("inventory matches", result.stdout)
        self.assertNotEqual(self.run_focus(outcome="missing").returncode, 0)
        self.previews("PreviewA", "PreviewB")
        self.assertNotEqual(self.run_focus().returncode, 0)
        self.previews("PreviewB")
        self.assertNotEqual(self.run_focus().returncode, 0)
        self.assertEqual(len(list(self.inventory.glob("case-*/result.json"))), 1)

    def test_requested_dp_compares_with_constraints_independently_of_png_size(self):
        self.previews("PreviewA")
        for outcome, check in [("pass", "mismatch"), ("preset", "preset-only"),
                               ("exact", "matched"), ("partial", "matched")]:
            before = set(self.inventory.glob("case-*/result.json"))
            result = self.run_focus(outcome=outcome)
            self.assertEqual(result.returncode, 0, result.stderr)
            manifest, = set(self.inventory.glob("case-*/result.json")) - before
            viewport = json.loads(manifest.read_text())["viewport"]
            self.assertEqual(viewport["policy"], "exact" if outcome == "exact" else "preset")
            self.assertEqual(viewport["sizeCheck"], check)
            self.assertEqual(viewport["mismatchedAxes"], ["height"] if outcome == "pass" else [])
            self.assertEqual(viewport["root"]["maxDp"], [800, 360])
            self.assertEqual(viewport["root"]["locale"], "fr")
            self.assertEqual(viewport["root"]["fontScale"], 1.5)
            self.assertEqual(viewport["pngPx"], [1000, 625])
        self.assertNotEqual(self.run_focus(outcome="missing-viewport").returncode, 0)

    def test_focus_rejects_wildcards_missing_and_duplicate_names_and_updates(self):
        for case in ("*", "PreviewA[0]", "Absent"):
            self.assertNotEqual(self.run_focus(case).returncode, 0)
        self.baseline.write_text(self.baseline.read_text() * 2)
        self.assertNotEqual(self.run_focus().returncode, 0)
        self.assertNotEqual(self.run_checker("--module", ":feature:example", "--update", "--focus", "PreviewA").returncode, 0)
        self.assertFalse(list(self.inventory.glob("case-*")))

    def test_focus_preserves_actual_expected_and_diff_for_the_requested_failure(self):
        self.previews("PreviewA", outcome="<failure/>")
        result = self.run_focus(outcome="failure")
        self.assertEqual(result.returncode, 1, result.stderr)
        manifest, = self.inventory.glob("case-*/result.json")
        data = json.loads(manifest.read_text())
        self.assertFalse(data["passed"])
        self.assertEqual(data["scope"], "single-case")
        self.assertEqual(data["run"], manifest.parent.name)
        for key in ("actual", "expected", "diff"):
            self.assertTrue((manifest.parent / data[key]).is_file())

    def test_only_local_shortcut_allows_incremental_prerequisites(self):
        for target in ("screenshot-verify", "screenshot-inventory-record", "screenshot-verify-fast"):
            with self.subTest(target=target):
                result = subprocess.run(
                    ["make", "-n", target, "MODULE=:feature:savedfilters", "GRADLE_RUNNER=./gradlew"],
                    cwd=SCRIPT.resolve().parents[2], check=True, capture_output=True, text=True,
                )
                command, = [line for line in result.stdout.splitlines() if "verifyPaparazziDebug" in line]
                fast = target == "screenshot-verify-fast"
                self.assertEqual("--rerun-tasks" in command, not fast)
                self.assertEqual("-Pbillionbeers.screenshot.incremental=true" in command, fast)
                self.assertIn(":feature:savedfilters:verifyPaparazziDebug", command)
                self.assertIn("--continue", command)
                self.assertIn("check-screenshot-inventory.py", result.stdout)

    def test_matching_inventory_passes(self):
        result = self.run_checker()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("matches (2", result.stdout)
        self.assertIn("no orphaned generated goldens", result.stdout)

    def test_gradle_can_shorten_report_filenames(self):
        self.report.rename(self.report.with_name("TEST-co-1TL4KILK1FCHM.ScreenshotTest.xml"))
        result = self.run_checker()
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_dropped_preview_fails_and_names_the_missing_entry(self):
        inventory = self.inventory / "module.tsv"
        inventory.write_text(inventory.read_text(encoding="utf-8").splitlines()[0] + "\n", encoding="utf-8")
        self.previews("PreviewA")
        result = self.run_checker()
        self.assertEqual(result.returncode, 1)
        self.assertIn("Missing x1: module / PreviewB", result.stderr)

    def test_update_records_current_inventory(self):
        (self.inventory / "module.tsv").write_text(
            "module\tPreviewC\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewC\tgroup\tdevice\n",
            encoding="utf-8",
        )
        self.previews("PreviewC")
        result = self.run_checker("--update")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("PreviewC", self.baseline.read_text(encoding="utf-8"))

    def test_scoped_verification_ignores_other_modules(self):
        (self.inventory / "module.tsv").write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n",
            encoding="utf-8",
        )
        self.baseline.write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n"
            "com.simtop.billionbeers.feature.favorites\tPreviewB\tDARK\t1.0\ten\tLTR\tcompact\tPreviewB\tgroup\tdevice\n",
            encoding="utf-8",
        )
        self.previews("PreviewA")
        result = self.run_checker("--module", ":feature:example")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("matches (1", result.stdout)

    def test_scoped_update_preserves_other_module_baseline_rows(self):
        (self.inventory / "module.tsv").write_text(
            "module\tPreviewC\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewC\tgroup\tdevice\n",
            encoding="utf-8",
        )
        other = "com.simtop.billionbeers.feature.favorites\tPreviewB\tDARK\t1.0\ten\tLTR\tcompact\tPreviewB\tgroup\tdevice"
        self.baseline.write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n"
            + other + "\n",
            encoding="utf-8",
        )
        self.previews("PreviewC")
        result = self.run_checker("--update", "--module", "feature:example")
        self.assertEqual(result.returncode, 0, result.stderr)
        contents = self.baseline.read_text(encoding="utf-8")
        self.assertIn("PreviewC", contents)
        self.assertIn(other, contents)
        self.assertNotIn("PreviewA", contents)

    def test_scoped_verification_detects_a_module_with_no_remaining_previews(self):
        (self.inventory / "module.tsv").write_text("", encoding="utf-8")
        self.baseline.write_text(
            "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n",
            encoding="utf-8",
        )
        result = self.run_checker("--module", ":feature:example")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("empty", result.stderr)

    def test_stale_golden_fails_even_after_preview_inventory_is_updated(self):
        current = "module\tPreviewA\tLIGHT\t1.0\ten\tLTR\tcompact\tPreviewA\tgroup\tdevice\n"
        (self.inventory / "module.tsv").write_text(current, encoding="utf-8")
        self.baseline.write_text(current, encoding="utf-8")
        self.previews("PreviewA")
        image_dir = self.module / "src/test/snapshots/images"
        image_dir.mkdir(parents=True)
        for preview in ("PreviewA", "PreviewB"):
            golden = image_dir / (
                "com.simtop.billionbeers.screenshot_ModuleScreenshotTest_snapshot["
                f"{preview}]_{preview.lower()}.png"
            )
            golden.touch()

        result = self.run_checker()

        self.assertEqual(result.returncode, 1)
        self.assertIn(
            "Orphan: module / feature/example/src/test/snapshots/images/",
            result.stderr,
        )
        self.assertIn("snapshot[PreviewB]", result.stderr)

    def test_discovery_cannot_hide_missing_duplicate_or_zero_results(self):
        for names in [[], ["PreviewA"], ["PreviewA", "PreviewA"], ["PreviewA", "PreviewB", "Extra"]]:
            with self.subTest(names=names):
                self.previews(*names)
                result = self.run_checker()
                self.assertIn("JUnit screenshot mismatch", result.stderr)
                self.assertNotEqual(result.returncode, 0)

    def test_unsuccessful_cases_block_updates_and_preserve_diffs(self):
        diff = self.module / "build/paparazzi/failures/delta.png"
        diff.parent.mkdir(parents=True)
        diff.write_bytes(b"diff")
        self.baseline.write_text("unchanged")
        for tag in ("skipped", "failure", "error"):
            with self.subTest(tag=tag):
                self.previews("PreviewA", "PreviewB", outcome=f"<{tag}/>")
                result = self.run_checker("--update")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("did not pass", result.stderr)
                self.assertEqual(self.baseline.read_text(), "unchanged")
                self.assertEqual(diff.read_bytes(), b"diff")

    def test_stale_report_and_wrong_owner_fail(self):
        os.utime(self.report, (1, 1))
        self.assertIn("stale JUnit", self.run_checker().stderr)
        self.report.rename(self.manual.parent / self.report.name)
        self.assertNotEqual(self.run_checker("--module", ":feature:example").returncode, 0)

    def test_manual_catalog_is_required_in_full_and_can_run_alone(self):
        self.manual.unlink()
        self.assertIn("SimpleScreenshotTest", self.run_checker().stderr)
        self.assertEqual(self.run_checker("--module", ":feature:example").returncode, 0)
        self.write_report(self.catalog, "SimpleScreenshotTest", ["simple_text_screenshot"])
        (self.inventory / "module.tsv").unlink()
        result = self.run_checker("--module", ":catalog")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Verified 1 fresh", result.stdout)

    def test_missing_module_cannot_shrink_update_scope(self):
        (self.inventory / "module.tsv").unlink()
        before = self.baseline.read_bytes()
        self.assertNotEqual(self.run_checker("--update").returncode, 0)
        self.assertEqual(before, self.baseline.read_bytes())


if __name__ == "__main__":
    unittest.main()
