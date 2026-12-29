#!/usr/bin/env python3
"""Check the first managed phone run before targeted repetitions replace its XML."""

import json
from pathlib import Path
import subprocess
import sys


def main(root: Path) -> int:
    graph = json.loads((root / "build/reports/module-graph/modules.json").read_text())
    directories = {node["path"]: node["relativeDirectory"] for node in graph["nodes"]}
    lanes = {"ciGroupDebugAndroidTest": "phone-debug", "ciGroupAndroidDeviceTest": "phone-kmp"}
    tasks = graph["verificationTasks"]["instrumented"]
    if not tasks:
        sys.exit("No managed phone tasks registered")
    failed = False
    for task in tasks:
        module, name = task.rsplit(":", 1)
        result = subprocess.run([
            sys.executable, str(Path(__file__).with_name("validate-test-lane-reports.py")),
            lanes[name], str(root / directories[module]),
        ])
        if result.returncode:
            print(f"::error::{task} did not supply passing phone evidence", file=sys.stderr)
            failed = True
    return int(failed)


if __name__ == "__main__":
    sys.exit(main(Path.cwd()))
