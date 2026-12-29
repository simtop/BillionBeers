#!/usr/bin/env python3
"""Deterministic tests for the packaged Desktop CLI smoke helper."""

from __future__ import annotations

import plistlib
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path
from unittest.mock import patch

from smoke_desktop_distribution import SmokeError, smoke_distribution, smoke_upgrade


class DesktopDistributionSmokeTest(unittest.TestCase):
    def make_app(self, root: Path, script: str) -> Path:
        app = root / "BillionBeers.app"
        contents = app / "Contents"
        executable = contents / "MacOS" / "BillionBeers"
        executable.parent.mkdir(parents=True)
        executable.write_text(script)
        executable.chmod(0o755)
        (contents / "Info.plist").write_bytes(
            plistlib.dumps(
                {
                    "CFBundleExecutable": "BillionBeers",
                    "CFBundleIdentifier": "com.simtop.billionbeers.desktop",
                    "CFBundlePackageType": "APPL",
                }
            )
        )
        return app

    def test_cli_smoke_checks_output_and_database_creation(self) -> None:
        script = """#!/bin/sh
set -eu
data_dir=""
while [ "$#" -gt 0 ]; do
  if [ "$1" = "--data-dir" ]; then data_dir="$2"; shift 2; else shift; fi
done
mkdir -p "$data_dir"
database="$data_dir/beers_database.db"
printf 'sqlite\\n' > "$database"
printf 'Reading the local catalog at %s\\n' "$database"
printf 'Loaded 0 beers from local data\\n'
"""
        with tempfile.TemporaryDirectory() as directory:
            database_path, output = smoke_distribution(self.make_app(Path(directory), script))
            self.assertTrue(database_path.name == "beers_database.db")
            self.assertIn("Loaded 0 beers from local data", output)

    def test_upgrade_rejects_a_launcher_that_only_echoes_the_favorite(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            app = self.make_app(Path(directory), "#!/bin/sh\necho 'upgrade: Amber Ale'\n")
            with self.assertRaisesRegex(SmokeError, "did not migrate"):
                smoke_upgrade(app)

    def test_upgrade_rejects_lost_favorite(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            app = self.make_app(Path(directory), "#!/bin/sh\necho 'No favorite beers'\n")
            with self.assertRaisesRegex(SmokeError, "did not return"):
                smoke_upgrade(app)

    def test_upgrade_checks_the_original_database_and_cleans_up(self) -> None:
        def launch(executable, data_dir, mode, timeout):
            self.assertEqual("--favorites", mode)
            with closing(sqlite3.connect(data_dir / "beers_database.db")) as db, db:
                self.assertEqual((8,), db.execute("PRAGMA user_version").fetchone())
                self.assertEqual((0, 1), db.execute("SELECT availability, is_favorite FROM beers").fetchone())
                db.execute("ALTER TABLE beers ADD COLUMN catalog_page INTEGER")
                db.execute("ALTER TABLE beers ADD COLUMN catalog_index INTEGER")
                db.execute("PRAGMA user_version = 9")
                db.execute("UPDATE room_master_table SET identity_hash='179d1443168a7bd43bb571d43f75291f'")
                if change_flag:
                    db.execute("UPDATE beers SET availability=1")
            return "upgrade: Amber Ale"

        with tempfile.TemporaryDirectory() as directory:
            app = self.make_app(Path(directory), "#!/bin/sh\nexit 1\n")
            with patch("smoke_desktop_distribution._run_cli", side_effect=launch) as run:
                change_flag = False
                smoke_upgrade(app)
                self.assertFalse(run.call_args.args[1].exists())
                change_flag = True
                with self.assertRaisesRegex(SmokeError, "availability"):
                    smoke_upgrade(app)
                self.assertFalse(run.call_args.args[1].exists())

    def test_nonzero_exit_is_rejected(self) -> None:
        script = "#!/bin/sh\nprintf 'failure\\n' >&2\nexit 3\n"
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(SmokeError, "exited with 3"):
                smoke_distribution(self.make_app(Path(directory), script))

    def test_missing_database_is_rejected(self) -> None:
        script = """#!/bin/sh
set -eu
data_dir=""
while [ "$#" -gt 0 ]; do
  if [ "$1" = "--data-dir" ]; then data_dir="$2"; shift 2; else shift; fi
done
database="$data_dir/beers_database.db"
printf 'Reading the local catalog at %s\\n' "$database"
printf 'Loaded 0 beers from local data\\n'
"""
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(SmokeError, "did not create a database"):
                smoke_distribution(self.make_app(Path(directory), script))

    def test_non_executable_launcher_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            app = self.make_app(Path(directory), "#!/bin/sh\nexit 0\n")
            (app / "Contents/MacOS/BillionBeers").chmod(0o644)
            with self.assertRaisesRegex(SmokeError, "not executable"):
                smoke_distribution(app)


if __name__ == "__main__":
    unittest.main()
