"""Portable locale fixtures. Run from any checkout with Python alone."""
from pathlib import Path
import tempfile
import unittest

from check_locales import check


TITLE = '<string name="title">%1$s has %2$d</string>'
COUNT = '<plurals name="count"><item quantity="other">%1$d</item></plurals>'


class LocaleTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def write(self, text, locale="", name="strings.xml", owner="app/src/main/res"):
        folder = self.root / owner / ("values-" + locale if locale else "values")
        folder.mkdir(parents=True, exist_ok=True)
        (folder / name).write_text(f"<resources>{text}</resources>", encoding="utf-8")

    def test_same_resource_contract_on_both_hosts(self):
        for owner in ("app/src/main/res", "shared/src/commonMain/composeResources"):
            self.write(TITLE, owner=owner)
            self.write(COUNT, name="counts.xml", owner=owner)
            self.write(TITLE.replace("%1$s has %2$d", "%2$d for %1$s") + COUNT, "es", owner=owner)
            self.assertEqual(check(self.root, ["es"]), [])
            for bad, message in (
                (COUNT.replace("other", "one"), "missing other"),
                (COUNT.replace("%1$d", "%1$s"), "placeholder mismatch"),
                (COUNT.replace("count", "extra"), "unknown"),
                ("", "missing"),
            ):
                with self.subTest(owner=owner, bad=bad):
                    self.write(TITLE + bad, "es", owner=owner)
                    self.assertIn(message, "\n".join(check(self.root, ["es"])))
            self.write(TITLE + COUNT, "es", owner=owner)

    def test_unstaged_and_generated_sources(self):
        for folder in ("build", "bin", "node_modules", "rod", ".gradle", "gradle-user-home", "DerivedData"):
            self.write(TITLE, owner=f"{folder}/copy/src/main/res")
        self.assertEqual(check(self.root, ["es"]), [])
        self.write(TITLE)
        self.write(TITLE, "es")
        self.assertEqual(check(self.root, ["es"]), [])
        self.assertIn("values-fr", "\n".join(check(self.root, ["es", "fr"])))

    def test_default_exclusion_does_not_hide_unexpected_translation(self):
        hidden = '<string name="internal" translatable="false">x</string>'
        self.write(hidden)
        self.assertEqual(check(self.root, ["es"]), [])
        self.write(hidden, "es")
        self.assertIn("unknown", "\n".join(check(self.root, ["es"])))

    def test_split_duplicate_and_empty_value(self):
        self.write(TITLE)
        self.write(TITLE, "es")
        self.write(TITLE, "es", "other.xml")
        self.assertIn("duplicate", "\n".join(check(self.root, ["es"])))
        self.write('<string name="blank"> </string>', "es", "other.xml")
        self.assertIn("empty", "\n".join(check(self.root, ["es"])))

    def test_android_formatting(self):
        self.write('<string name="value">%1$08.2f %%s %n %2$S</string>')
        self.write('<string name="value">%2$s %1$f</string>', "es")
        self.assertEqual(check(self.root, ["es"]), [])
        self.write('<string name="value">%2$s %1$d</string>', "es")
        self.assertIn("placeholder mismatch", "\n".join(check(self.root, ["es"])))

    def test_literal_percent_in_compose_prose(self):
        owner = "shared/src/commonMain/composeResources"
        self.write('<string name="rate">%1$d% of total</string>', owner=owner)
        self.write('<string name="rate">%1$d% del total</string>', "es", owner=owner)
        self.assertEqual(check(self.root, ["es"]), [])

    def test_compose_requires_numbered_arguments(self):
        owner = "shared/src/commonMain/composeResources"
        self.write(TITLE, owner=owner)
        for token in ("%s", "%1$f", "%1$02d", "%0$s"):
            self.write(TITLE.replace("%1$s", token), "es", owner=owner)
            self.assertIn("numbered Compose", "\n".join(check(self.root, ["es"])))

    def test_each_plural_item_needs_a_quantity_even_with_a_fallback(self):
        for owner in ("app/src/main/res", "shared/src/commonMain/composeResources"):
            self.write(COUNT, owner=owner)
            for attribute in ("", ' quantity=" "'):
                with self.subTest(owner=owner, attribute=attribute):
                    extra = f"<item{attribute}>%1$d</item>"
                    self.write(COUNT.replace("</plurals>", extra + "</plurals>"), "es", owner=owner)
                    self.assertIn("missing plural quantity", "\n".join(check(self.root, ["es"])))
            self.write(COUNT, "es", owner=owner)
            self.assertEqual(check(self.root, ["es"]), [])

    def test_arrays_and_duplicate_quantities(self):
        array = '<string-array name="items"><item>%s</item><item>%d</item></string-array>'
        self.write(array + COUNT)
        self.write(array.replace("%s", "%d") + COUNT.replace("</plurals>", '<item quantity="other">%1$d</item></plurals>'), "es")
        errors = "\n".join(check(self.root, ["es"]))
        self.assertIn("placeholder mismatch", errors)
        self.assertIn("repeated plural", errors)


if __name__ == "__main__":
    unittest.main()
