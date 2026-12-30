#!/usr/bin/env python3
"""Check French and Spanish string resources against their default resource tables."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
from check_locales import check


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--repo-root", type=Path, default=ROOT
    )
    args = parser.parse_args()
    root = args.repo_root.resolve()
    if not root.is_dir():
        print(f"Locale parity check error: invalid repository root {root}", file=sys.stderr)
        return 2
    errors = check(root, ["fr", "es"])

    if errors:
        print("Locale parity check failed:", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1

    print("French and Spanish string resources match their default keys and placeholders")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
