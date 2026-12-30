#!/usr/bin/env python3
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("check-locale-parity.py")


class LocaleParityTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.resource_dir = self.root / "feature" / "src" / "main" / "res"
        self.paths = {}
        for locale in ("", "-fr", "-es"):
            path = self.resource_dir / f"values{locale}" / "strings.xml"
            path.parent.mkdir(parents=True)
            self.paths[locale or "default"] = path
        self.write(
            "default",
            '<resources><string name="title">%1$s has %2$d beers</string>'
            '<string name="internal" translatable="false">Internal</string>'
            '<plurals name="count"><item quantity="one">%1$d beer</item>'
            '<item quantity="other">%1$d beers</item></plurals></resources>',
        )
        self.write(
            "-fr",
            '<resources><string name="title">%2$d bières pour %1$s</string>'
            '<plurals name="count"><item quantity="one">%1$d bière</item>'
            '<item quantity="many">%1$d bières</item>'
            '<item quantity="other">%1$d bières</item></plurals></resources>',
        )
        self.write(
            "-es",
            '<resources><string name="title">%2$d cervezas para %1$s</string>'
            '<plurals name="count"><item quantity="one">%1$d cerveza</item>'
            '<item quantity="other">%1$d cervezas</item></plurals></resources>',
        )

    def tearDown(self):
        self.temporary.cleanup()

    def write(self, locale, content):
        self.paths[locale].write_text(content, encoding="utf-8")

    def run_checker(self):
        return subprocess.run(
            [sys.executable, SCRIPT, "--repo-root", self.root],
            text=True, capture_output=True, timeout=10,
        )

    def check(self):
        result = self.run_checker()
        self.assertEqual(result.returncode, 1 if result.stderr else 0, result.stderr)
        return result.stderr.splitlines()

    def test_bad_root_returns_usage_error(self):
        self.root = self.root / "missing"
        self.assertEqual(self.run_checker().returncode, 2)

    def test_default_only_android_and_compose_resources_require_both_locales(self):
        compose_default = (
            self.root
            / "web"
            / "src"
            / "commonMain"
            / "composeResources"
            / "values"
            / "strings.xml"
        )
        compose_default.parent.mkdir(parents=True)
        compose_default.write_text(
            '<resources><string name="compose_title">Catalog</string></resources>',
            encoding="utf-8",
        )

        self.paths["-fr"].unlink()
        self.paths["-es"].unlink()
        errors = "\n".join(self.check())

        for resource_dir in (self.resource_dir, compose_default.parent.parent):
            for locale in ("fr", "es"):
                self.assertIn(
                    f"{resource_dir}/values-{locale}: missing", errors
                )

    def test_deleting_both_locales_is_detected(self):
        self.paths["-fr"].unlink()
        self.paths["-es"].unlink()

        errors = "\n".join(self.check())

        for locale in ("fr", "es"):
            self.assertIn(
                f"{self.resource_dir}/values-{locale}: missing", errors
            )

    def test_default_with_only_nontranslatable_entries_needs_no_locales(self):
        self.write(
            "default",
            '<resources><string name="internal" translatable="false">Internal</string></resources>',
        )

        self.paths["-fr"].unlink()
        self.paths["-es"].unlink()
        self.assertEqual(self.check(), [])

    def test_matching_locales_allow_reordered_arguments_and_plural_categories(self):
        self.assertEqual(self.check(), [])

    def test_missing_and_extra_keys_fail(self):
        self.write("-es", '<resources><string name="extra">Extra</string></resources>')

        errors = self.check()

        self.assertTrue(any("missing title" in error for error in errors))
        self.assertTrue(any("unknown extra" in error for error in errors))

    def test_placeholder_type_or_position_changes_fail(self):
        self.write(
            "-es",
            '<resources><string name="title">%1$d cervezas para %2$s</string>'
            '<plurals name="count"><item quantity="one">%1$d cerveza</item>'
            '<item quantity="other">%1$d cervezas</item></plurals></resources>',
        )

        self.assertTrue(any("placeholder mismatch" in error for error in self.check()))

    def test_escaped_percent_is_not_an_argument(self):
        for locale in self.paths:
            value = "Literal %%s: %1$d" if locale == "default" else "%1$d"
            self.write(locale, f'<resources><string name="format">{value}</string></resources>')
        self.assertEqual(self.check(), [])

    def test_spanish_plural_needs_other_even_when_placeholders_match(self):
        path = self.paths["-es"]
        self.write("-es", path.read_text().replace('<item quantity="other">%1$d cervezas</item>', ''))
        self.assertIn("missing other", "\n".join(self.check()))

    def test_one_missing_locale_fails(self):
        self.paths["-es"].unlink()
        self.assertIn("values-es: missing title", "\n".join(self.check()))

    def test_orphan_locale_tables_without_default_fail(self):
        self.paths["default"].unlink()
        errors = "\n".join(self.check())
        for locale in ("fr", "es"):
            self.assertIn(f"values-{locale}: unknown title", errors)


if __name__ == "__main__":
    unittest.main()
