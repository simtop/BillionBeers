#!/usr/bin/env bash
# Run the runner-generated script with Bash failure semantics. The command alone owns its verdict.
log=$(mktemp "$RUNNER_TEMP/ci-step.XXXXXXXX") || exec bash -eo pipefail "$1"
trap 'rm -f "$log"' EXIT
bash -eo pipefail "$1" 2>&1 | tee "$log"
status=${PIPESTATUS[0]}
if (( status != 0 )); then
  python3 -I .github/scripts/ci-step-summary.py "$log" || echo "::warning::Could not summarize the failed step"
fi
exit "$status"
