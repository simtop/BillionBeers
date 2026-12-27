"""Run the generator against isolated copies of the repository's feature declarations."""

import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def snapshot(directory):
    return {p.relative_to(directory): p.read_bytes() for p in directory.rglob("*") if p.is_file()}


class DevAppTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        for feature in ("favorites", "beersearch", "beerdetail", "beerbrowse"):
            path = Path("feature", feature, "build.gradle.kts")
            (self.root / path.parent).mkdir(parents=True)
            shutil.copyfile(ROOT / path, self.root / path)
        self.settings = self.root / "settings.gradle.kts"
        self.settings.write_text('include(":app")\n')
        self.original = self.settings.stat()

    def generate(self, *args, success=True):
        result = subprocess.run(
            ["bash", ROOT / "scripts/new-dev-app.sh", *args],
            cwd=self.root, capture_output=True, text=True,
        )
        self.assertEqual(success, result.returncode == 0, result.stderr)
        self.assertEqual(self.original.st_ino, self.settings.stat().st_ino)
        self.assertEqual(self.original.st_mtime_ns, self.settings.stat().st_mtime_ns)
        return result.stdout if success else result.stderr

    def test_favorites_and_repeat(self):
        self.assertIn("make install MODULE=:app-dev-favorites", self.generate("favorites"))
        app = self.root / "app-dev-favorites"
        source = app / "src/main/java/com/simtop/billionbeers/devfavorites"
        self.assertIn("FavoritesScreen(onBeerClick = {})", (source / "MainActivity.kt").read_text())
        fake = (source / "di/DevFakesModule.kt").read_text()
        self.assertIn("FakeBeersRepository(initialBeers = favorites)", fake)
        self.assertEqual(2, fake.count("isFavorite = true"))
        generated = snapshot(app)
        self.assertNotIn(b"TODO", b"".join(generated.values()))
        for path, content in generated.items():
            with self.subTest(path=path):
                self.assertEqual(content, (ROOT / app.name / path).read_bytes())
        (app / "README.md").write_text("Local edit")
        before = snapshot(self.root)
        self.assertIn("already exists", self.generate("favorites", success=False))
        self.assertEqual(before, snapshot(self.root))

    def test_manual_scaffold_uses_actual_target(self):
        output = self.generate("favorites", "BeerSearch", ":feature:beersearch")
        self.assertIn("manual scaffold", output)
        app = self.root / "app-dev-favorites"
        self.assertIn('":feature:beersearch"', (app / "build.gradle.kts").read_text())
        self.assertTrue(list(app.rglob("DevBeerSearchApplication.kt")))
        for name in ("MainActivity.kt", "DevFakesModule.kt"):
            self.assertIn("TODO", next(app.rglob(name)).read_text())

    def test_rejections_leave_no_output(self):
        (self.root / "feature/plain").mkdir()
        (self.root / "feature/plain/build.gradle.kts").write_text('plugins { id("java") }')
        before = snapshot(self.root)
        for args, message in [
            ((), "lowercase"), (("../escape",), "lowercase"),
            (("favorites", "bad/name"), "PascalCase"),
            (("favorites", "Valid", ":feature::favorites"), "invalid Gradle"),
            (("missing",), "missing module"), (("plain",), "regular Android feature"),
            (("favorites", "Valid", ":feature:missing"), "missing module"),
            (("beerdetail",), "dynamic feature"), (("beerbrowse",), "dynamic feature"),
        ]:
            with self.subTest(args=args):
                self.assertIn(message, self.generate(*args, success=False))
                self.assertEqual(before, snapshot(self.root))


if __name__ == "__main__":
    unittest.main()
