"""Portable JUnit checks with synthetic reports, runnable outside CI."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from junit_evidence import evaluate


PASS = '<testsuite tests="1"><testcase classname="Map" name="draw"/></testsuite>'
PARTIAL = ('<testsuite tests="2" skipped="1"><testcase classname="Map" name="draw"/>'
           '<testcase classname="Map" name="zoom"><skipped/></testcase></testsuite>')
OWNER = dict(name="atlas", reports="atlas/run/*.xml", skips="allow")


class EvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.folder = self.root / "atlas/run"
        self.folder.mkdir(parents=True)
        self.file = self.folder / "result.xml"

    def check(self, xml, **options):
        self.file.write_text(xml)
        return evaluate(self.root, [{**OWNER, **options}])

    def test_missing_owner_and_stale_paths(self):
        self.file.write_text(PASS)
        (self.folder.parent / "previous.xml").write_text(PASS)
        missing = dict(name="chart", reports="chart/run/*.xml", skips="allow")
        result = evaluate(self.root, [OWNER, missing])
        self.assertFalse(result["ok"])
        self.assertIn("chart: no JUnit reports", result["problems"][0])
        self.file.unlink()
        self.assertFalse(evaluate(self.root, [OWNER])["ok"])

    def test_unrelated_suite_cannot_satisfy_two_owners(self):
        self.file.write_text(PASS)
        result = evaluate(self.root, [OWNER, dict(OWNER, name="second")])
        self.assertIn("already used", result["problems"][0])

    def test_multi_suite_skips_and_required_methods(self):
        xml = f"<testsuites>{PASS}{PARTIAL}</testsuites>"
        result = self.check(xml, required=["Map.draw"])
        self.assertTrue(result["ok"])
        self.assertEqual(2, result["owners"][0]["executed"])
        self.assertEqual(1, result["owners"][0]["skipped"])
        self.assertFalse(self.check(xml, skips="reject")["ok"])
        self.assertFalse(self.check(xml, required=["Map.draw", "Map.zoom"])["ok"])
        self.assertFalse(self.check(xml, required=["Other.draw"])["ok"])

    def test_counts_only_and_case_evidence(self):
        counts = '<testsuite tests="2" skipped="1"/>'
        self.assertTrue(self.check(counts)["ok"])
        self.assertFalse(self.check(counts, cases_only=True)["ok"])
        self.assertTrue(self.check("<testsuite><testcase/></testsuite>", cases_only=True)["ok"])
        self.assertFalse(self.check('<testsuite tests="1" skipped="1"/>')["ok"])

    def test_malformed_or_failed_document_cannot_hide_beside_success(self):
        (self.folder / "good.xml").write_text(PASS)
        for xml in ("<bad", "<other/>", '<testsuite tests="-1"/>', '<testsuite tests="many"/>',
                    '<testsuite tests="1" skipped="2"/>', '<testsuite tests="1" failures="1"/>',
                    '<testsuite tests="1"><testcase><error/></testcase></testsuite>',
                    '<testsuite><testcase><failure/></testcase></testsuite>'):
            with self.subTest(xml=xml):
                self.assertFalse(self.check(xml)["ok"])

    def test_reject_bad_config_and_links(self):
        for owners in ([], [OWNER, OWNER], [dict(OWNER, reports="../*.xml")],
                       [dict(OWNER, skips="ignore")], [dict(OWNER, required="Map.draw")]):
            with self.subTest(owners=owners), self.assertRaises(ValueError):
                evaluate(self.root, owners)
        target = self.root / "unrelated.xml"
        target.write_text(PASS)
        self.file.symlink_to(target)
        self.assertFalse(evaluate(self.root, [OWNER])["ok"])

    def test_cli_relative_root_summary_and_exit_codes(self):
        request = self.root / "run.json"
        for owners, code in (([], 2), ([OWNER], 1), ([OWNER], 0)):
            if code == 0:
                self.file.write_text(PASS)
            request.write_text(json.dumps(dict(root=".", owners=owners)))
            result = subprocess.run(
                [sys.executable, Path(__file__).with_name("junit_evidence.py"), request],
                capture_output=True, text=True,
            )
            self.assertEqual(code, result.returncode, result.stderr)
            self.assertEqual(code == 0, json.loads(result.stdout)["ok"])
            self.assertEqual(code != 0, bool(result.stderr))


if __name__ == "__main__":
    unittest.main()
