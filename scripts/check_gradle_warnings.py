#!/usr/bin/env python3
"""Check Gradle's --warning-mode all deprecation headers without external tools."""

from __future__ import annotations

import re
import sys
from pathlib import Path


KNOWN_WARNINGS = (
    re.compile(r"^The Configuration\.setVisible\(boolean\) method has been deprecated\."),
    re.compile(r"^The ReportingExtension\.file\(String\) method has been deprecated\."),
    re.compile(r"^Using a Project object as a dependency notation has been deprecated\."),
    re.compile(r"^Using the enum type KotlinNativeBundleArtifactsTypes as an attribute value type has been deprecated\."),
    re.compile(r"^Using type 'org\.jetbrains\.compose\.reload\.gradle\.HotReloadUsageType'.*has been deprecated\."),
)
STACKTRACE_HINT = "full stack trace of this deprecation warning"


def read_warning_headers(log_path: Path) -> list[tuple[int, str]]:
    with log_path.open(encoding="utf-8") as log_file:
        warnings = []
        has_output = False
        for line_number, raw_line in enumerate(log_file, start=1):
            line = raw_line.rstrip("\r\n")
            normalized = line.strip()
            if not normalized:
                continue
            has_output = True
            if "deprecated" not in normalized.lower():
                continue
            if STACKTRACE_HINT in normalized.lower():
                continue

            # Kotlin script/compiler diagnostics use the `w:` format. This inventory checks
            # Gradle's own warning-mode headers; their paired Gradle deprecation is still caught.
            if line.startswith("w: ") or line.startswith("Problem found: Kotlin compiler:"):
                continue

            # Gradle warning headers start at column zero; indented trace details are not headers.
            if line[:1].isspace():
                continue
            warnings.append((line_number, line))
        if not has_output:
            raise ValueError("no non-blank Gradle output")
        return warnings


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print("usage: check-gradle-warnings.sh <gradle-output-log>", file=sys.stderr)
        return 2

    log_path = Path(argv[1])
    if not log_path.is_file():
        print(f"::error::Gradle warning log does not exist or is not a file: {log_path}")
        return 1

    try:
        warnings = read_warning_headers(log_path)
    except (OSError, ValueError) as error:
        print(f"::error::Could not read Gradle warning log {log_path}: {error}")
        return 1

    if not warnings:
        print("No Gradle deprecation warnings emitted. Remove any obsolete entries from docs/gradle-compatibility.md.")
        return 0

    unexpected = [
        (line_number, line)
        for line_number, line in warnings
        if not any(pattern.match(line) for pattern in KNOWN_WARNINGS)
    ]
    if unexpected:
        print("::error::Unexpected Gradle deprecation output; update the owning code or explicitly document an upstream contract.")
        for line_number, line in unexpected:
            print(f"{line_number}:{line}")
        return 1

    print("Only the documented upstream Gradle warnings were emitted:")
    for line_number, line in warnings:
        print(f"{line_number}:{line}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main(sys.argv))
    except Exception as error:  # Keep parser failures nonzero and visibly distinct from a clean log.
        print(f"::error::Gradle warning parser failed: {error}", file=sys.stderr)
        raise SystemExit(2)
