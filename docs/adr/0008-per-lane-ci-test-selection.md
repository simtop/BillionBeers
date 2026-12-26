# 0008: Per-lane CI test selection with verdict adoption

## Status

Accepted. Extends the blanket path filter added in PR #110 (recorded in the `changes` job comment,
never given an ADR); PRs #117, #119, #120, #121.

## Context

The five CI test lanes — unit, Paparazzi screenshot, Gradle Managed Device instrumented, Apple
native, and Web — include the expensive platform validations. PR #110 already skipped the Android
lanes when a PR's whole diff was docs/skills/scripts. What it could not do is anything finer: a PR that touches code
*anywhere* ran the full suite on *every* push, including the push that only re-records a golden
image or only edits an ADR.

The interesting cases are the ones where a push cannot affect a lane that has already passed:
re-recording screenshots after a Paparazzi failure, fixing a unit test, tweaking docs on a code PR.
Re-running an unaffected lane proves nothing, and at scale it dominates: this mechanism was built
here deliberately as a rehearsal for a work project whose lanes cost 20 minutes (unit), 30
(screenshot) and 40 (UI on Firebase), where the same push pattern wastes ~90 minutes.

The naive version of this is dangerous. Since the `CI Gate` treats `skipped` as pass (ADR-less, see
its job comment), a lane that skips is *asserting* it would have passed. Get that assertion wrong
and a red PR silently turns green.

## Decision

**A lane runs if the push could affect it, or if its verdict on the previous head was not green.
Otherwise it adopts that green verdict and skips.** Red stays red; green stays green.

The implementation is `.github/scripts/detect-change-scope.sh`, which emits one output per lane.

### 1. The rules live in exactly one function

`classify_path` maps one changed file onto the lanes it can affect. Both levels of the filter call
it — "is this whole PR inert?" and "what did this push touch?" — so there is a single place to edit
when the rules change, and no second copy to drift. Its final `else` runs everything, so an
unrecognised path is never silently skipped.

The current map: common production sources → all five lanes; common tests → unit and native;
Apple production/test sources → native; goldens and `screenshot/` test sources → screenshot;
`src/androidTest/` → instrumented; other `src/test/` → unit; Wasm production/test sources →
unit, screenshot, instrumented and Web; `scripts/coverage-check.sh`,
`scripts/test-tier-inventory.sh` and `scripts/test-tier-inventory-test.py` → unit;
Web verifier and smoke scripts → Web; docs, skills, local notes and other scripts → inert;
everything else → all five. The always-run formatting job runs the release version, release
preflight, and local Web image proxy fixtures.

The unit/screenshot split is only sound because the build already partitions them the same way:
`billionbeers.android.screenshot.gradle.kts` excludes `com.simtop.billionbeers.screenshot.*` from
plain test runs and includes only it in Paparazzi runs. **If that filter changes, this map changes
with it.**

### 2. The script lives under `.github/`, not `scripts/`

`scripts/` is inert. A filter that could classify an edit to itself as inert would be able to skip
validating its own change.

### 3. Lane verdicts belong to one PR and tested base

The filter verifies the synthetic merge parents against the event's base and head. It records the
PR number, tested base, and five selection decisions in a successful step name. GitHub's jobs
API exposes that step even when the run's PR association is empty. A later run adopts verdicts
only from the same PR and tested base. A skipped lane counts as green only when the previous
successful filter explicitly deselected it.

Anchoring on the aggregate `CI Gate` instead, as #117 originally did, was measurably wrong. The
gate goes red when *any* job fails, including ones that say nothing about test freshness. On a PR
being fixed over several pushes, the first fix push is cheap (the other lanes still hold
`success`), but from the second push onward their conclusion is `skipped` under a red gate, so
nothing is trusted and every unaffected lane re-runs — exactly the case the mechanism exists to
speed up. Note `CI Gate` success implies filter success, so this rule skips in a strict superset of
the old one's cases.

The gate anchor was also periodically forcing a full re-execution. That reduced repeated adoption,
but it made unaffected lanes rerun on any unrelated gate failure. The weekly full-PR validation in
§8 now provides a separate freshness bound while keeping per-push adoption anchored to the filter.

The `CI Gate` requires every selected lane and always-run job to succeed. The selector must emit
all five decisions. The gate also checks that each skip matches the event or lane selection.

### 4. The pushed range is a direct tree diff, not a merge-base diff

`git diff BEFORE AFTER`, never `BEFORE...AFTER`. A force-push that *drops* a commit makes the new
head an ancestor of the old one, so the merge base **is** the new head and a three-dot diff reports
zero files — measured. The filter would then adopt verdicts from a tree that still contained the
reverted code. The two-dot form reports the revert as a change and runs everything.

### 5. Everything uncertain fails open

Non-PR events, except the verified post-merge master case in §7, a PR's first run, an unreachable
`before` (the normal outcome of a force-push, since the orphaned commit is never fetched), no or
unreadable previous run, a non-numeric run id, a renamed job, and a previous run still in flight all
run the full suite. Skipping a real test is the costly mistake; an extra run is minutes.

### 6. Merge-group candidates always run complete validation

The required workflow subscribes to GitHub's `merge_group: checks_requested` event. A merge-group
SHA represents the latest base plus the queued entries, not the already-tested pull-request head, so
it goes through the existing non-PR fail-open branch and runs all five test lanes. It never adopts
a PR-head verdict. The same stable `CI Gate` is then reported for branch protection.

### 7. Post-merge runs may reuse a verified PR result only for the identical tree

Master pushes and manual runs on `master` may skip the five heavy lanes only when the current
commit is the exact merge commit of one merged, same-repository PR and a bounded proof artifact
from that PR's newest CI run establishes the same tested tree. The proof records the actual
checkout commit, tree, workflow blob, repository and PR identities, run and attempt, and event.
The selector independently resolves the merged PR, source run, required job results, artifact,
checkout commit parents, tree, and workflow blobs through the GitHub API. The source workflow
blob must also match the workflow at the PR base, so a PR cannot change its own proof producer and
then authorize reuse after merge. The tested base must be the merged commit's first parent, and
every heavy lane and required static check must have executed successfully. The source run
must succeed on attempt 1 except for the single allocation retry described below. Missing, stale, skipped, ambiguous, expired, or inconsistent evidence
runs the full suite. Pull requests, merge groups, and all other events keep the existing
selection behavior. The dependency API job must succeed, and the master-only failure reporter
must skip in the source PR run. The selector rejects missing, duplicate, or unexpected
jobs. Logs identify validation rejections without exposing API or parser error details.

A second successful attempt can qualify only when one Mac job never acquired a runner.
GitHub must confirm both acquisition failure and arm64 capacity constraints. The first
attempt must show zero steps and runner ID zero for that job. Only the expected-jobs
check may fail in the first gate. The same run and head must then show a fresh success
for that Mac job on the same label and a new successful gate with an attempt-two proof.
Every other successful job must match its original verdict, runner, timestamps and steps.
GitHub assigns copied results new job IDs, so a new ID alone cannot establish execution.
This exception avoids repeating every heavy lane after a capacity miss like PR #645.
Any other retry, changed evidence or unavailable annotation falls back to full validation.
The exception leaves Desktop selection and Apple cache recovery unchanged.

The proof is produced inline in the final `CI Gate`, after all required jobs succeed, then uploaded
as a 30-day artifact. The `changes` job only consumes it for later master validation. The first
merge that changes the CI workflow cannot reuse its PR result because the PR-base workflow differs.
The merged, reviewed workflow version can then issue proofs for later eligible runs.
Even with valid proof, master runs the Apple lane when the component cache needs recovery
(§10). The gate requires that selected lane to succeed.

For an operator-requested full master validation, manually dispatch CI with
`gh workflow run ci.yml --ref master -f force_full=true`. This bypasses the verified-result lookup
and runs all five heavy lanes; the default remains reuse when exact proof is available. PR and
merge-group selection is unaffected.

### 8. Weekly full validation bounds PR verdict reuse

The `Weekly full PR CI` workflow runs every Monday at 05:00 UTC and dispatches one run of itself
for each open PR targeting `main` or `master`, including forks. The dispatcher uses the workflow
and script from the scheduled master commit. Each PR run resolves its merge commit and verifies
its parents against the PR's base and head before calling the shared CI workflow. Every CI job
checks out the pinned commit. The run's concurrency group is specific to the PR and separate from
master validation. Failed dispatch requests fail the scheduler. Build results appear on the
individual PR runs.

The shared CI call sets `force_full=true` and uses a GitHub-enforced read-only cache token. Jobs
that check out the PR run without persisted Git credentials. The Web and iOS packets record the
dispatch SHA and the tested merge SHA separately. A manual run of `Weekly full PR CI` can validate
one open PR by supplying its number.

This scheduled run is a freshness backstop. Normal PR pushes retain the one-run verdict adoption
behavior above, and merge-group validation still runs the full suite independently.

Weekly Full Protect uses a separate Monday schedule in `ci.yml` to test the scheduled commit on
`master` regardless of the open PR queue. It bypasses post-merge reuse and requires all five test
lanes plus Desktop packaging. The run summary links its commit. Current-head results use the same
master failure issue as push and manual runs.

### 9. Observe module impact before enabling narrower execution

Repository Checks produces an advisory `ci-impact-shadow` artifact on each PR. The report uses the
current Gradle project graph and the verification tasks registered on the reporting host, including
KMP task exclusions. An absent host-specific task is not proof that a target has no tests. The report
traverses reverse dependencies across every configuration, including runtime, KSP, and test-helper
edges. Platform source sets constrain the candidate tiers. Production changes include consumers;
test-only changes stay with their owner. Plain JVM test helpers also invalidate that module's
screenshots. Android production changes retain app integration candidates because Play delivery
is not an ordinary app-to-feature compile dependency.

Unknown paths, build changes, and unknown source sets select the complete inventory. An invalid
model or unavailable diff produces an explicit unavailable report. Neither case changes execution.
The report writes no workflow outputs and cannot authorize a skipped lane or a verified-result
proof. Coverage, architecture, build-logic, report checks, tablet journeys, and release smoke keep
their existing scope. Configured task counts include empty and cached tasks, so they are not test
counts or estimates of time saved.

The Apple and screenshot lanes also archive Gradle HTML profiles and JSON task summaries. Summed
task durations include parallel work and must not be reported as wall clock. The existing phase
timings remain the wall-clock evidence. Apple Gradle commands are profiled; the Xcode host phase
retains its separate command timing. Screenshot verification keeps `--rerun-tasks` while its
compilation and execution costs are observed. Diagnostic failures do not suppress test failures.

The `ci-impact-work` artifact joins those candidates with unit, screenshot, and managed-device
profiles after the lanes finish. The report requires matching run, attempt, checkout, and producer
identities. Missing, malformed, failed, or carried-forward profiles remain unavailable. Verification
aggregates delegate to concrete test tasks, so attribution uses module ownership rather than an
exact aggregate-task-name match. Executed test work, cached/skipped task work, and other work stay
separate; test tasks from owners absent from the configured inventory remain explicitly unmapped.

Work outside candidate owners is an observation, not a promise that CI can remove it. Full coverage,
tablet journeys, release smoke, compilation, shared dependencies, and setup still constrain execution.
The JSON records unobserved configured owners and repeated task invocations across root-build
commands. Separate build-logic checks stay full and outside this measurement. Summed work can exceed
wall time because tasks overlap. The aggregate CI gate publishes this diagnostic
without changing its test verdict or verified-result proof conditions.

When a unit, screenshot, or managed-device test step fails, the same artifact includes its failed
JUnit cases by module owner. The comparison requires the candidate report and failure evidence
from the same run, attempt, and checkout, with the expected lane as producer. A failed case from
an owner outside the candidates flags a possible omission. Unmapped owners, unreadable reports,
and failed commands without exact testcases require investigation. A failed lane can produce
failure evidence even when its timing comparison is unavailable.

Narrower execution requires a separate decision after full-run comparisons and omission probes
show which failures the candidate set would miss. The acceptance evidence must include resources,
generated sources, shared helpers, dynamic delivery, renames, and deletions. It must also preserve
complete coverage and distinguish partial test results from a full-suite reuse proof.

Keep production source changes scoped to the owner and its transitive consumers, including test
helpers and generators. Retain app integration tests for dynamic routes and use both paths of a
rename. Treat default strings, localized strings, and drawables as module resources. For example,
`brand_beer.xml` reaches both the splash screen and the shared image placeholder through XML
aliases. Kotlin imports alone miss those consumers. A locale exception requires verified test
locale and fallback behavior, with separate localized coverage and resource validation.
[Resource qualifiers](https://developer.android.com/guide/topics/resources/providing-resources.html)

The Affected Tests locale pilot reads the base and checkout XML for three Android resource
tables. It reports known cases for plain value changes to Spanish navigation labels, French
filter form labels, and the French Saved Filters title. Use `make affected-tests` to inspect
the committed diff against `CI_IMPACT_BASE`. The report falls back to the regular candidates
for mixed changes, edits outside the listed keys, and structural changes to the XML.
The measured report compares actual screenshot and device failures with the pilot's cases.
An observed failure outside the plan calls for review. Lint, linking, test execution, and
merge requirements continue to use the regular workflow.

If a later pilot needs variant precision, extend the Gradle export with `ResolutionResult` for
the relevant test and runtime configurations. Use the public AGP Variant API for merged Android
artifacts, and cover the export with Gradle TestKit. Keep policy in the Python report and include
packaging and app integration relationships alongside the resolved classpaths.
[Gradle dependency graph API](https://docs.gradle.org/current/userguide/dependency_graph_resolution.html) ·
[AGP Variant API](https://developer.android.com/build/extend-agp)

#### November 2026 check

Actions job and step timestamps covered 50 recent PR runs across 24 PRs from November 1 through 9
UTC. The 23 successful first attempts that executed all five test lanes covered 20 PRs.

| Lane | Median job time | Last prerequisite to finish |
|---|---:|---:|
| Unit | 10m53s | 0 of 23 |
| Screenshot | 6m17s | 1 of 23 |
| Managed device | 19m42s | 5 of 23 |
| Native | 29m26s | 17 of 23 |
| Web | 5m12s | 0 of 23 |

The median from the first job start to the gate completing was 36m52s. For each run, subtracting
the last unaffected prerequisite's finish from the last prerequisite's finish gives a ceiling for
making all three candidate-covered jobs instantaneous. The median ceiling was zero. This
calculation excludes queue time before the first job and assumes the other jobs take the same
time. A single unit-test-only change had an 8m20s ceiling. The full unit lane would still need its
coverage command, and the managed-device lane would still need its tablet and release-smoke work.
[Sample start](https://github.com/simtop/BillionBeers/actions/runs/41290099537) ·
[Unit-test-only change](https://github.com/simtop/BillionBeers/actions/runs/42380662345) ·
[Sample end](https://github.com/simtop/BillionBeers/actions/runs/42534919931)

In the last sampled run, the Apple simulator command took 901 seconds. Its Gradle profile
recorded 2,325 summed seconds of linking and 82 of test tasks. On the first managed-device
command, device setup accounted for 1,466 summed seconds, compared with 1,278 in test tasks.
These overlapping task totals explain where the runners spent work. The wall-clock ceiling
above comes from Actions timestamps. [Sample profiles](https://github.com/simtop/BillionBeers/actions/runs/42534919931)

Seven of eight inspected shadow reports selected the full inventory. Dependency and workflow edits
accounted for six, and a Detekt baseline edit accounted for the seventh. The one sampled screenshot
failure had a JUnit case owned by `:app`, which the full fallback included. A controlled replay
omitting `:app` flagged that case. This verifies the comparison and supplies one failure observation.
[Screenshot failure](https://github.com/simtop/BillionBeers/actions/runs/42529321206)

Keep module selection in shadow mode. A later execution pilot should first identify a cohort where
the affected lane is on the critical path, then compare matched full and candidate runs at the
same checkout and cache conditions. Use at least 30 distinct representative PRs, a provisional
15% median gate-time improvement, and zero missed known failures in replay and omission probes.
Report runner minutes and selection overhead alongside wall time. Keep full weekly, merge-group,
and release validation, and run the full affected tier for uncertain graph or resource inputs.
Develocity covers Gradle JVM tests, including Android unit tests. Most device tests and Apple
simulator tests fall outside that scope, and the coverage run needs complete execution.
[Develocity test compatibility](https://docs.develocity.ai/2026.3/guides/predictive-test-selection/#test-compatibility)

### 10. Preserve verified Kotlin/Native components between CI runs

[Run 40663275577](https://github.com/simtop/BillionBeers/actions/runs/40663275577) produced the first
hosted task profiles. Apple compilation took 534 seconds, framework linking 644 seconds, and the
simulator-test command 496 seconds. Most simulator task work also came from linking test binaries.
The job restored Gradle state but rebuilt Kotlin/Native library caches in a fresh `.konan` tree.
[Kotlin recommends preserving these components](https://kotlinlang.org/docs/native-improving-compilation-time.html#preserve-downloaded-and-cached-components-between-builds).

A run-isolated probe held the source, configuration, runner image, Xcode, and Gradle cache inputs
constant. The first attempt missed; a Native-only retry restored its exact entry. Both passed:

| [Run 40705326577](https://github.com/simtop/BillionBeers/actions/runs/40705326577) | Cache restore + copy | Apple compile | Framework links | Host build | Simulator-test command | Snapshot + save | Whole job | Passed cases |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Attempt 1, miss | 0s | 3m10s | 8m47s | 53s | 6m32s | 1m27s | 22m52s | 263 |
| Attempt 2, hit | 1m02s | 3m17s | 3m29s | 1m26s | 2m51s | 0s | 15m19s | 263 |

The hit restored a 621,201,198-byte compressed archive. XML test identities and test-task outcomes
matched: all 12 non-empty simulator test tasks executed in both attempts. Each framework link's
profiled task work fell from about 509 seconds to 177 seconds. The fixture, design-system, and
presentation test links fell from 350/349/303 seconds to 47/53/64 seconds. These overlapping task
durations explain the improvement; they are not added to calculate wall time.

The observed whole-job reduction was 7m33s (33%). Removing the miss's 87-second snapshot/save cost
still leaves a 6m06s (28.5%) gap, above the experiment's 20% threshold after hit transfer overhead.
Compilation, host build, and simulator boot were slower on the hit, so those phases do not explain
the gain. This pair establishes successful reuse and a useful measured ceiling, not a steady-state
speedup estimate; small performance claims still require repeated samples under ADR 0009.

Normal CI therefore preserves only Native dependencies and the selected compiler, including its
library caches. A staged copy excludes `*.lock` and `*.lck` before archiving; cache-action negated
globs alone do not filter descendants when the tar input is a parent directory. Gradle state stays
under its existing cache owner. No simulator, app build output, or test report enters this cache.

The [v2 key](../../.github/scripts/native-cache.py) identifies the runner OS, architecture,
image version, Xcode version, Kotlin compiler version and component directories.
Project sources, build scripts and unrelated catalog changes leave it unchanged. There are
no restore-prefix keys, and only an exact hit is copied into `.konan`. Unknown identity or cache
errors retain full Apple verification. Compilation, both framework links, host build, simulator
tests, report validation, and simulator evidence remain blocking on hits and misses.

A successful full validation can publish a missing entry only on a `master` push or a manual
`master` validation of the master commit. PRs, merge groups, and dispatched PR validations restore only.
The first successful full master validation seeds the cache; until then, runs compile normally.
Runner-image changes deliberately require a new entry.

A cold PR can pass every test but cannot publish its components. When its result was reused
on master, the only trusted publisher could be skipped indefinitely. This happened after
[PR #635](https://github.com/simtop/BillionBeers/pull/635) and
[PR #637](https://github.com/simtop/BillionBeers/pull/637) missed the same key.

After verifying the full PR proof, the master selector checks the Apple job for one successful
`Applied Native cache <key>` step. Its name records the exact key only after the filtered copy
succeeds. The selector checks that the full key is still listed under `refs/heads/master`
because entries can disappear between a hit and the merge. A miss, ambiguous evidence or
unavailable inventory selects Apple again while retaining the other four verified results.
The trusted runner computes its own identity and runs normal verification before any save.
No PR archive or PR-supplied cache key is used to populate master. A manual master dispatch
with `force_full=true` remains available if publication fails.

Gradle snapshots and Native components share repository cache storage. On December 21,
two PR builds missed a previously restored Native key. After master republished it, Gradle
dependencies and transforms accounted for 9.21 GB of an 11.40 GB snapshot. The screenshot
job alone wrote another 1.28 GB of those entries after restoring a similar volume.
The inventory cannot establish the cause of an individual miss.

Keep Detekt, dependency guard and screenshot Gradle caches read-only even on master.
These jobs can still restore existing entries and use cross-job fallback. Unit, instrumented,
Android Lint and Native builds retain their existing publishing rules. Compare unchanged-key
misses and master cache volume alongside dependency fetch failures and elapsed time in the
three affected jobs. Restore individual writers if their extra downloads outweigh the benefit.
Never relax Native identity checks to recover a miss.

## Consequences

Validated live rather than by argument. A docs-only push skipped all five lanes with the gate
green; a push touching only a plain unit test ran unit alone, adopting from a run where all five
had genuinely executed; and the safety property was tested directly by making the unit lane red and
then pushing docs — **the red lane re-ran and failed again, and the gate stayed red.**

Costs and sharp edges worth knowing:

- **A force-push or rebase runs everything.** Correct — a rebase changes the code under test — but
  at work, where strict branch protection makes "Update branch" frequent, this is a real recurring
  cost.
- **A rapid second push loses adoption for in-flight lanes.** Concurrency cancels the previous run;
  lanes still running report a null conclusion and are not trusted. Lanes that had already finished
  keep `success` and are still adopted, so the loss is partial.
- **Job names are matched as literal strings.** A rename disables adoption for that lane and only
  makes CI slower, with no failure to notice — so an absent name emits a `::warning::`. This is
  keyed on the name being absent, not on the conclusion being unreadable, because a job that is
  merely unfinished looks identical to a renamed one otherwise.
- **The map is now the only thing standing between a stale verdict and a green PR.** Shared test
  *compilation* is still covered (a compile break fails whichever lane re-runs); shared *behaviour*
  is not.

## Rejected: two-way screenshot sharding

PR #200 evaluated a static two-runner split over all seven modules and 273 goldens. Stable aggregate
semantics worked, and both assignments were already balanced:

| Run | `browse-detail` | `design-list-search` | Lane wall clock | Total job work |
|---|---:|---:|---:|---:|
| `33597137353` | 4m15s | 4m28s | 4m34s | 8m47s |
| `33598554628` | 4m22s | 4m15s | 4m30s | 8m42s |

Against the ten-run `master` median of 5m18s, the candidate median improved wall clock by only about
14.5% while increasing runner work by about 65%. That misses both experiment thresholds (20% faster,
less than 50% more work). A greedy module repartition cannot fix this: the existing shards differed
by only 13 seconds and then 7 seconds; duplicated checkout, JDK/Gradle setup, LFS, and shared
compilation are the cost. Keep one screenshot job unless the module graph or runner setup changes
materially.

The experiment also exposed a pre-existing empty artifact: Paparazzi's HTML reporter is disabled for
Gradle 9 compatibility, so `build/reports/paparazzi` contains no files on a green run. CI now archives
the JUnit XML under `build/test-results` instead. Screenshot failures remain separate PNG artifacts
whose filenames identify the failed snapshot configuration.

## Rejected: splitting architecture checks out of the unit lane

PR #203 added timing-only instrumentation around the unit lane's six existing commands. Six live
samples were then normalized against the unaffected Detekt job from the same run; the sixth was a
full rerun of the post-merge PR #204 commit rather than a different code change.

| Run | Unit tests | Architecture checks | Coverage | Measured phases | Whole job | Detekt | Job / Detekt |
|---|---:|---:|---:|---:|---:|---:|---:|
| `33652279325` | 3m43s | 11s | 11s | 4m05s | 4m31s | 1m00s | 4.52x |
| `33653205398` | 4m26s | 12s | 12s | 4m50s | 5m35s | 57s | 5.88x |
| `33657305914` | 2m53s | 11s | 11s | 3m15s | 3m38s | 50s | 4.36x |
| `33659002183` | 3m12s | 16s | 12s | 3m40s | 4m07s | 53s | 4.66x |
| `33660584195`, attempt 1 | 2m34s | 9s | 8s | 2m51s | 3m36s | 42s | 5.14x |
| `33660584195`, attempt 3 | 3m33s | 8s | 9s | 3m51s | 4m28s | 1m12s | 3.72x |

The medians are 3m23s for `make test`, 11s for Konsist plus both resolved architecture checks,
11s for coverage, 3m46s for all measured phases, and 4m18s for the whole job. Unit execution is
about 90.3% of measured phase time; the architecture bundle is about 4.9%. Dividing each sample by
its same-run Detekt duration changes the variance, not the conclusion: architecture remains only
8–16 seconds while runner allocation moves the whole job between 3m36s and 5m35s.

Moving the architecture checks to a parallel job therefore has a theoretical median saving of only
11 seconds, about 4% of the existing job and far below the 20% experiment threshold, before paying
for another checkout, JDK/Gradle setup, and configuration. Unit-test sharding is also premature:
it needs artifact-based JaCoCo merging and an omission mutation to prove aggregate coverage cannot
silently pass, while the unit lane already finishes well before the managed-device lane that sets
the current CI critical path. Keep the single unit job and its timing summary. Revisit only if unit
execution becomes the critical path or its topology changes materially.

## Hosted unit compiler memory

The unit lane runs all KMP browser tests alongside Android/JVM tests. With the locally measured
2 GiB Kotlin daemon heap, hosted run `36839525307` failed linking
`:shared:presentation:compileTestDevelopmentExecutableKotlinWasmJs` with
`OutOfMemoryError: GC overhead limit exceeded`; no failing test assertion was established.
The separate Web lane passed but does not compile every module's browser tests.

The unit job therefore overrides only its compiler heap to 4 GiB and limits Gradle to two workers.
It keeps the complete test inventory and local defaults. Runner capacity is logged before testing,
and archived compiler GC logs record the actual heap and collection behavior. This is a targeted
OOM mitigation, not a measured optimal heap or a CI speedup claim. Reassess from hosted evidence
if compilation still fails or machine memory becomes the constraint.

## Rejected: walking back more than one run

When the previous run was cancelled or is still in flight, its lanes are untrusted and re-run. The
obvious improvement is to walk further back to the last run where the lane actually executed.

Rejected because it is not a lookup, it is the classification problem again — recursively. To trust
a verdict from N runs ago you must prove that *every* intermediate diff was neutral for that lane,
so a single wrong link in the chain silently invalidates the conclusion, and the chain is
unbounded. The failure mode is the worst one available (a skipped lane that should have run) and
the payoff is bounded by how often people push twice in quick succession. The one-run lookback
fails open instead, which costs a few minutes and cannot be wrong.

The weekly full-PR run in §8 bounds coasting without recursively classifying multiple push diffs.
An operator can also force all lanes on a specific master validation with `force_full=true`.

## Notes for reuse elsewhere

- **Branch protection must require only the aggregate gate.** A skipped lane never reports a
  status, so a *required* lane check would leave the PR permanently pending.
- **No third-party action is used.** `git`, `gh` and `jq` only, consistent with ADR 0006's
  preference for pinned binaries over marketplace actions. Where a repo already uses
  `dorny/paths-filter`, keep it for classification and add only the adoption lookup — path
  classification is the half dorny already does well, and verdict adoption is the half it has no
  concept of.
- **Paginate the jobs lookup.** A sharded matrix can exceed 100 jobs in one run; a lane whose job
  falls off the first page reads as renamed and quietly stops being adopted.
