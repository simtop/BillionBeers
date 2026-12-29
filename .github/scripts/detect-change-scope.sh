#!/usr/bin/env bash
# Change-scope detector with per-lane verdict adoption. Called by the `changes` job in
# .github/workflows/ci.yml - the job comment there has the short version of the design.
#
# Inputs (env, set by the workflow step):
#   EVENT_NAME    github.event_name
#   EVENT_ACTION  github.event.action
#   BASE_SHA      github.event.pull_request.base.sha
#   PR_CONTEXT    PR number and base from verified synthetic merge parents
#   BEFORE/AFTER  github.event.before / .after (previous and new PR head on synchronize)
#   REPO          github.repository
#   GH_TOKEN      token with actions:read (for the previous run's job conclusions)
#   GITHUB_OUTPUT
#
# Outputs: unit / screenshot / instrumented / native / web - "true" means that lane runs.
# --desktop-package writes a separate selection from the exact event range, without verdict adoption.
#
# Soundness rules - keep these when editing:
# - This file must live under .github/ (NOT scripts/): scripts/ is in the safe-list, and an edit
#   to the filter itself has to run the full suite so it validates itself.
# - The pushed range is the direct tree diff BEFORE -> AFTER, NOT a merge-base diff: a force-push
#   that *drops* a code commit changes the tree without adding commits and must still classify
#   as code.
# - "Green" means the job succeeded, or was skipped in a run where THIS filter job succeeded and
#   explicitly deselected the lane. Both require evidence for the same PR and tested base.
#   The trust anchor is the filter job, not the
#   aggregate CI Gate: the filter's decision that lane L could skip does not become unsound because
#   some other lane M failed. Anchoring on the gate instead made adoption collapse on any red PR -
#   from the second push onward every unaffected lane rerun, which is the exact case (a PR being
#   fixed over several pushes) the mechanism exists to speed up. A cancelled run is still handled:
#   its unstarted lanes are `cancelled`, not `skipped`, so they fail open.
# - Every uncertainty fails open to running everything: non-PR events (including merge-group
#   candidates), first run of a PR, unreachable BEFORE, no or unreadable previous run, renamed
#   jobs, a previous run still in flight. Skipping a real test is the costly mistake; an extra run
#   is just minutes. Merge groups must validate their synthetic base-plus-queue SHA from scratch,
#   never inherit a verdict from the PR head.
# - The unit/screenshot split mirrors the test filter in
#   build-logic/convention/src/main/kotlin/billionbeers.android.screenshot.gradle.kts: plain test
#   runs exclude com.simtop.billionbeers.screenshot.*, Paparazzi runs include only it, and the
#   package lives in a `screenshot/` source folder. If that filter changes, this map changes with
#   it. Test *compilation* is still shared - but a compile break fails whichever lane reruns, so
#   the gate catches it even when the other lane adopted green. What is NOT covered is *behavioural*
#   sharing: a helper under `src/test/` outside a `screenshot/` folder that a hand-written screenshot
#   test depends on would let the screenshot lane adopt a stale green. No such helper exists today
#   (:catalog is the only module with hand-written screenshot tests and it has no other test
#   sources). If that changes, a plain `src/test/` edit in a module that also holds screenshot tests
#   has to set a_screenshot too.
set -euo pipefail

emit() {
  echo "unit=$1" >> "$GITHUB_OUTPUT"
  echo "screenshot=$2" >> "$GITHUB_OUTPUT"
  echo "instrumented=$3" >> "$GITHUB_OUTPUT"
  echo "native=$4" >> "$GITHUB_OUTPUT"
  echo "web=$5" >> "$GITHUB_OUTPUT"
  echo "Decision: unit=$1 screenshot=$2 instrumented=$3 native=$4 web=$5 ($6)"
  # Also surface it on the run page: "why did that lane not run?" should not require opening a log.
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    { echo "### Test lane selection"
      echo ""
      echo "$6"
      echo ""
      echo "| lane | runs |"
      echo "|---|---|"
      echo "| Unit Tests | $1 |"
      echo "| Screenshot Tests (Paparazzi) | $2 |"
      echo "| Instrumented Tests | $3 |"
      echo "| Native Tests (Apple) | $4 |"
      echo "| Web Tests (Wasm/static) | $5 |"
    } >> "$GITHUB_STEP_SUMMARY"
  fi
}

# =============================================================================
# THE RULE SET - the only block to edit when changing which lanes a change runs
# =============================================================================
# classify_path maps ONE changed file onto the lanes it can affect, by setting
# a_unit / a_screenshot / a_instrumented / a_native / a_web. A file that sets none of them is inert:
# no test lane can be affected by it.
#
# Both levels of the filter go through this one function - level 1 (is the whole
# PR inert?) and level 2 (what did this push touch?) - so path knowledge lives in
# exactly one place. Adding a rule here changes both.
#
# First match wins, so order matters. The final `else` is the safety net: an
# unrecognised path runs everything, which is what stops a new kind of file from
# being silently skipped. Only add a branch above it when you can say why the
# lanes you are excluding cannot be affected - that claim is now the only thing
# standing between a stale verdict and a green PR.
#
# fastlane/ holds Play Store listing metadata only - description text and store
# screenshots, written by scripts/play-listing.sh. Nothing there is compiled, read at
# runtime, or asserted on by a test, so no lane can be affected by it.
INERT_RE='^(docs/|rod/|imagesForReadme/|fastlane/|\.claude/skills/|scripts/)'
classify_path() {
  local f="$1"
  if [ "$f" = "scripts/coverage-check.sh" ]; then
    a_unit=true # the unit lane executes it (make coverage-check)
  elif [ "$f" = ".github/scripts/check-room-schemas.py" ] || [ "$f" = ".github/scripts/test_check_room_schemas.py" ]; then
    a_unit=true # the always-run format lane tests this guard; unit changes run it after Room compilation
  elif [ "$f" = "scripts/ios-framework-build.sh" ] || [ "$f" = ".github/scripts/test_ios_framework_build.py" ]; then
    a_native=true # the Apple lane builds the Xcode host through this Gradle bridge
  elif [ "$f" = "qa/project.config.json" ] || [[ "$f" == skills/agent-qa/scripts/*.py ]] || [ "$f" = "scripts/test_qa_integration.py" ]; then
    : # QA discovery contracts run in always-run format checks; no app test runner consumes them.
  elif [ "$f" = "qa/design-review.json" ] || [[ "$f" == skills/ui-design-review/scripts/*.py ]] || [ "$f" = "skills/ui-design-review/agents/openai.yaml" ]; then
    : # Local design-review tooling is not consumed by an app test lane.
  elif [ "$f" = "scripts/verify-release-smoke-artifacts.sh" ]; then
    a_instrumented=true # the instrumented lane executes it (make release-smoke)
  elif [ "$f" = "scripts/check_apk_size_budget.py" ] || [ "$f" = "config/apk-size-budget.txt" ]; then
    a_instrumented=true # the instrumented lane checks the budget after release-smoke assembly
  elif [ "$f" = "scripts/check_baseline_profile_mapping.py" ] || [ "$f" = "config/baseline-profile-max-missing-percent.txt" ]; then
    a_instrumented=true # the instrumented lane checks profile coverage against release-smoke mapping
  elif [ "$f" = "scripts/test_check_baseline_profile_mapping.py" ]; then
    : # the always-run format lane tests this release-smoke guard
  elif [ "$f" = "scripts/verify_web_release_artifacts.py" ] || [ "$f" = "scripts/test_verify_web_release_artifacts.py" ]; then
    a_web=true # the Web lane executes the release verifier and its tests
  elif [ "$f" = "scripts/verify_web_static.py" ] || [ "$f" = "scripts/test_verify_web_static.py" ] || [ "$f" = "scripts/smoke_web_distribution.cjs" ] || [ "$f" = "scripts/web_smoke_devtools.cjs" ] || [ "$f" = "scripts/test_web_smoke_devtools.cjs" ]; then
    a_web=true # the Web lane executes the static verifier, smoke and their tests
  elif [ "$f" = "scripts/verify_ios_simulator_artifacts.py" ] || [ "$f" = "scripts/test_verify_ios_simulator_artifacts.py" ]; then
    a_native=true # the native lane creates and verifies the simulator evidence packet
  elif [ "$f" = "scripts/test-tier-inventory.sh" ] || [ "$f" = "scripts/test-tier-inventory-test.py" ]; then
    a_unit=true # the unit lane executes the inventory and its fixture test
  elif [[ "$f" =~ $INERT_RE ]] || [[ "$f" == *.md ]] || [ "$f" = "LICENSE" ]; then
    : # inert - docs, skills, local notes, every other script
  elif [[ "$f" == */src/test/snapshots/* ]]; then
    a_screenshot=true # recorded goldens
  elif [[ "$f" == */src/test/* && "$f" == */screenshot/* ]]; then
    a_screenshot=true # screenshot-test source, excluded from plain test runs
  elif [[ "$f" == */src/commonMain/* ]]; then
    # Common production code can affect every consumer lane, including native.
    a_unit=true; a_screenshot=true; a_instrumented=true; a_native=true; a_web=true
  elif [[ "$f" == */src/ios*Main/* || "$f" == */src/ios*Test/* ]]; then
    a_native=true # Apple-only code is validated by the native lane, not Android lanes.
  elif [[ "$f" == */src/commonTest/* ]]; then
    a_unit=true; a_native=true # Common tests execute on JVM and the Apple simulator.
  elif [[ "$f" == */src/androidMain/* || "$f" == */src/jvmMain/* || "$f" == */src/wasmJsMain/* ]]; then
    # Target production code can affect every existing consumer lane, but not Apple native tests.
    a_unit=true; a_screenshot=true; a_instrumented=true
    if [[ "$f" == */src/wasmJsMain/* ]]; then a_web=true; fi
  elif [[ "$f" == */src/jvmTest/* || "$f" == */src/androidHostTest/* || "$f" == */src/wasmJsTest/* ]]; then
    a_unit=true # JVM/host/browser tests are not Apple simulator tests.
    if [[ "$f" == */src/wasmJsTest/* ]]; then a_web=true; fi
  elif [[ "$f" == */src/androidTest/* ]]; then
    a_instrumented=true
  elif [[ "$f" == */src/test/* ]]; then
    a_unit=true # plain unit-test source, excluded from Paparazzi runs
  else
    a_unit=true; a_screenshot=true; a_instrumented=true; a_native=true; a_web=true
  fi
}

# Classify a newline-separated file list, leaving the five a_* flags set.
classify_all() {
  a_unit=false; a_screenshot=false; a_instrumented=false; a_native=false; a_web=false
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    classify_path "$f"
  done <<< "$1"
}

if [[ "${1:-}" == "--desktop-package" ]]; then
  case "$EVENT_NAME" in
    pull_request) base="${PR_CONTEXT:+${BASE_SHA:-}}" ;;
    push) base="${BEFORE:-}" ;;
    merge_group) base="${BASE_SHA:-}" ;;
    workflow_dispatch)
      # Both a pinned PR merge and a default-branch dispatch can compare the checked-out tree
      # to its first parent. A full default-branch dispatch explicitly requests packaging.
      if [ "${FORCE_FULL:-}" = true ] && [ -z "${TESTED_SHA:-}" ]; then base=""
      else base=HEAD^1
      fi ;;
    *) base="" ;;
  esac

  selected=true
  if [ -n "$base" ] && git diff --quiet --no-ext-diff --no-renames "$base" HEAD -- \
    desktop-app/build.gradle.kts desktop-app/src/main \
    beer-database/schemas/ \
    beer-database/src/commonMain/kotlin/com/simtop/billionbeers/database/BeersDatabase.kt \
    beer-database/src/commonMain/kotlin/com/simtop/billionbeers/database/Migrations.kt \
    gradle/ gradle.properties build.gradle.kts settings.gradle.kts build-logic/ Makefile \
    .github/workflows/ci.yml .github/scripts/detect-change-scope.sh \
    scripts/verify_desktop_distribution.py scripts/smoke_desktop_distribution.py; then
    selected=false
  fi
  printf 'desktop_package=%s\n' "$selected" >> "$GITHUB_OUTPUT"
  echo "Desktop package selected: $selected"
  exit 0
fi

if [[ "${1:-}" == "--self-test" ]]; then
  assert_lanes() {
    local path="$1" expected_unit="$2" expected_screenshot="$3" expected_instrumented="$4" expected_native="$5" expected_web="$6"
    classify_all "$path"
    [[ "$a_unit" == "$expected_unit" && "$a_screenshot" == "$expected_screenshot" && "$a_instrumented" == "$expected_instrumented" && "$a_native" == "$expected_native" && "$a_web" == "$expected_web" ]] || {
      echo "KMP change-scope classification failed for $path: unit=$a_unit screenshot=$a_screenshot instrumented=$a_instrumented native=$a_native web=$a_web" >&2
      exit 1
    }
  }
  assert_lanes "feature/src/commonMain/kotlin/Contract.kt" true true true true true
  assert_lanes "feature/src/commonTest/kotlin/ContractTest.kt" true false false true false
  assert_lanes "feature/src/jvmTest/kotlin/JvmTest.kt" true false false false false
  assert_lanes "feature/src/androidHostTest/kotlin/HostTest.kt" true false false false false
  assert_lanes "feature/src/wasmJsTest/kotlin/BrowserTest.kt" true false false false true
  assert_lanes "feature/src/wasmJsMain/kotlin/Browser.kt" true true true false true
  assert_lanes "feature/src/iosArm64Main/kotlin/Native.kt" false false false true false
  assert_lanes "feature/src/iosArm64Test/kotlin/NativeTest.kt" false false false true false
  assert_lanes "feature/src/androidTest/kotlin/AndroidTest.kt" false false true false false
  assert_lanes "scripts/verify_web_static.py" false false false false true
  assert_lanes "scripts/prepare_release_version.py" false false false false false
  assert_lanes "scripts/release_preflight.py" false false false false false
  assert_lanes "scripts/web-image-proxy.py" false false false false false
  assert_lanes "scripts/test_web_image_proxy.py" false false false false false
  assert_lanes "scripts/smoke_web_distribution.cjs" false false false false true
  assert_lanes "scripts/web_smoke_devtools.cjs" false false false false true
  assert_lanes "scripts/test_web_smoke_devtools.cjs" false false false false true
  assert_lanes "qa/project.config.json" false false false false false
  assert_lanes "skills/agent-qa/scripts/project_index.py" false false false false false
  assert_lanes "skills/agent-qa/scripts/test_project_index.py" false false false false false
  assert_lanes "scripts/test_qa_integration.py" false false false false false
  assert_lanes "skills/agent-qa/SKILL.md" false false false false false
  assert_lanes "skills/ui-design-review/scripts/review.py" false false false false false
  assert_lanes "qa/design-review.json" false false false false false
  assert_lanes "skills/ui-design-review/agents/openai.yaml" false false false false false
  assert_lanes "scripts/verify_ios_simulator_artifacts.py" false false false true false
  assert_lanes "scripts/test_verify_ios_simulator_artifacts.py" false false false true false
  assert_lanes "scripts/test-tier-inventory.sh" true false false false false
  assert_lanes "scripts/test-tier-inventory-test.py" true false false false false
  assert_lanes ".github/scripts/check-room-schemas.py" true false false false false
  assert_lanes ".github/scripts/test_check_room_schemas.py" true false false false false
  assert_lanes "compose-multiplatform-fixture/build.gradle.kts" true true true true true
  assert_lanes "compose-multiplatform-fixture/karma.config.d/compose-resources.js" true true true true true
  assert_lanes "docs/guide.md" false false false false false
  assert_lanes "unknown/new-file.txt" true true true true true
  echo "KMP change-scope classifications passed"
  exit 0
fi

if [ "$EVENT_NAME" != "pull_request" ]; then
  emit true true true true true "non-PR event - complete validation"
  exit 0
fi

if [ -z "${PR_CONTEXT:-}" ]; then
  emit true true true true true "unverified PR checkout - failing open"
  exit 0
fi

CHANGED=$(git diff --no-renames --name-only "$BASE_SHA...HEAD")
echo "PR diff:"; echo "$CHANGED"
classify_all "$CHANGED"
if ! $a_unit && ! $a_screenshot && ! $a_instrumented && ! $a_native && ! $a_web; then
  emit false false false false false "docs/skills/scripts-only PR"
  exit 0
fi

if [ "$EVENT_ACTION" != "synchronize" ]; then
  emit true true true true true "first run of a code PR"
  exit 0
fi

if [ -z "${BEFORE:-}" ] || ! git cat-file -e "$BEFORE" 2>/dev/null; then
  emit true true true true true "previous head unreachable (force-push) - failing open"
  exit 0
fi

PUSHED=$(git diff --no-renames --name-only "$BEFORE" "$AFTER")
echo "Pushed diff ($BEFORE -> $AFTER):"; echo "$PUSHED"

classify_all "$PUSHED"

if $a_unit && $a_screenshot && $a_instrumented && $a_native && $a_web; then
  emit true true true true true "push touches code paths"
  exit 0
fi

# At least one lane is unaffected by this push. It may skip IFF its verdict on the previous
# head was green - look that up.
PREV_RUN=$(gh api "repos/$REPO/actions/workflows/ci.yml/runs?head_sha=$BEFORE&event=pull_request&per_page=1" \
  --jq '.workflow_runs[0].id // empty' || true)
# Must be a bare run id. On a transient API error (observed: HTTP 504) gh prints the error body to
# *stdout*, so this lands here as JSON rather than as the empty string - an emptiness check alone
# lets that text through into the next request URL. Anything that is not digits fails open.
if ! [[ "$PREV_RUN" =~ ^[0-9]+$ ]]; then
  emit true true true true true "no usable previous CI run for $BEFORE - failing open"
  exit 0
fi
# --paginate, because a single page caps at 100 jobs: a workflow with a sharded matrix can exceed
# that, and a lane whose job fell off page 1 would read as renamed - it still fails open, but you
# would lose adoption with no obvious cause. `jq -s` reassembles the per-page streams into one array.
JOBS=$(gh api --paginate "repos/$REPO/actions/runs/$PREV_RUN/jobs?per_page=100" \
  --jq '.jobs[] | {name, conclusion, steps: (if .name == "Detect change scope" then .steps else [] end)}' \
  | jq -s '.') || JOBS=""
# An API failure yields no stdout, which `jq -s` turns into "[]" rather than the empty string - so
# check both, or a failed fetch would fall through and warn about every job being "renamed".
if [ -z "$JOBS" ] || [ "$JOBS" = "[]" ]; then
  emit true true true true true "could not read jobs of previous run $PREV_RUN - failing open"
  exit 0
fi
echo "Previous run $PREV_RUN job conclusions: $JOBS"

PRIOR_LANES=$(jq -r --arg prefix "$PR_CONTEXT lanes " '
  [.[] | select(.name == "Detect change scope" and .conclusion == "success")
       | .steps[]? | select(.conclusion == "success")
       | .name | select(startswith($prefix)) | ltrimstr($prefix)]
  | if length == 1 then .[0] else empty end
' <<< "$JOBS" || true)
if ! [[ "$PRIOR_LANES" =~ ^[01]{5}$ ]]; then
  emit true true true true true "previous run lacks evidence for this PR and base - failing open"
  exit 0
fi

concl() {
  jq -r --arg n "$1" 'map(select(.name == $n)) | if length == 1 then .[0].conclusion // "missing" else "missing" end' <<< "$JOBS"
}

# Every name below is matched against the previous run's job list as a literal string, so renaming
# a job silently turns its lookup into "missing" -> nothing is ever adopted -> CI just quietly gets
# slower, with no failure to notice. Warn loudly instead.
#
# Warn on an absent *name*, not on a "missing" conclusion. The two are different and only the first
# means a rename: a job that is still running is listed by name with a null conclusion, which
# `concl` also reports as "missing". That happens whenever the previous run was superseded by this
# push (concurrency cancels it mid-flight), so keying the warning off `concl` would cry wolf on
# every rapid second push. The *decision* still fails open in both cases, which is what matters.
# (A PR that adds a lane trips this once, because the previous run predates the job - self-clearing.)
has_job() { echo "$JOBS" | jq -e --arg n "$1" 'any(.[]; .name == $n)' >/dev/null 2>&1; }
for n in "Detect change scope" "Unit Tests" "Screenshot Tests (Paparazzi)" \
  "Instrumented Tests (Gradle Managed Device)" "Native Tests (Apple)" \
  "Web Tests (Wasm/static)"; do
  has_job "$n" ||
    echo "::warning::Job '$n' not found in previous run $PREV_RUN - verdict adoption is disabled for it. If this job was renamed, update .github/scripts/detect-change-scope.sh to match."
done

was_green() {
  local c; c=$(concl "$1")
  [ "$c" = "success" ] || { [ "$c" = "skipped" ] && [ "$2" = "0" ]; }
}

decide() { # $1 = affected by this push, $2 = previous job name, $3 = prior selection bit
  if [ "$1" = "true" ]; then echo true
  elif was_green "$2" "$3"; then echo false
  else echo true
  fi
}

UNIT=$(decide "$a_unit" "Unit Tests" "${PRIOR_LANES:0:1}")
SCREENSHOT=$(decide "$a_screenshot" "Screenshot Tests (Paparazzi)" "${PRIOR_LANES:1:1}")
INSTRUMENTED=$(decide "$a_instrumented" "Instrumented Tests (Gradle Managed Device)" "${PRIOR_LANES:2:1}")
NATIVE=$(decide "$a_native" "Native Tests (Apple)" "${PRIOR_LANES:3:1}")
WEB=$(decide "$a_web" "Web Tests (Wasm/static)" "${PRIOR_LANES:4:1}")
emit "$UNIT" "$SCREENSHOT" "$INSTRUMENTED" "$NATIVE" "$WEB" \
  "per-lane: rerunning affected or previously-red lanes, adopting green verdicts from run $PREV_RUN"
