"""Write a local job summary without publishing arbitrary build output or requesting a token."""

import os
from pathlib import Path
import runpy
import sys


def main():
    renderer = runpy.run_path(str(Path(__file__).with_name("render-ci-pr-comment.py")))
    # Bound diagnostic processing. The Actions log retains the complete command output.
    with open(sys.argv[1], "rb") as stream:
        stream.seek(max(0, os.fstat(stream.fileno()).st_size - 2 * 1024 * 1024))
        log = stream.read().decode(errors="replace")
    error = renderer["error_excerpt"](log)
    env = os.environ
    url = f"{env['GITHUB_SERVER_URL']}/{env['GITHUB_REPOSITORY']}/actions/runs/{env['GITHUB_RUN_ID']}"
    if env.get("CI_CHECK_ID", "").isdigit():
        url += "/job/" + env["CI_CHECK_ID"]
    lines = [f"### Failed step · {env['CI_STEP_NAME']}", "", f"[Open the job log]({url})", ""]
    if "Dependency verification failed" in error:
        lines.append("Dependency verification failed. Inspect the verification report before retrying.")
    elif error == renderer["MAVEN_RATE_LIMIT"]:
        lines.append(error)
    if "AssertionError" in log or "AssertionFailedError" in log:
        lines.append("A test assertion also appears in the log. Inspect test failures before retrying.")
    with open(env["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        print("\n".join(lines), file=summary)


if __name__ == "__main__":
    main()
