# CI diagnostics

`CI PR Diagnosis` maintains one `<!-- billionbeers-ci:diagnosis -->` bot comment per pull request.
It reconciles on CI and preparation events, including successful completions. It executes only reporting
code from the default branch, never the PR checkout,
its build scripts, or code from an artifact. Fork PRs do not receive comment-write permissions.
Changes to this trusted reporter take effect after merging into the default branch.

## While CI is running

Open the run summary when a build step fails. Steps using `ci-step.sh` write the step name and a
direct job link before exiting. This covers the timed phases, lint, dependency checks, formatting
and Desktop packaging. The summary uses the final reporter's classifier on the last 2 MiB of
command output. It flags verification failures, Maven Central rate limiting and assertion evidence
without copying arbitrary log text. Follow the link for the complete log and check for other errors.

This path needs no token, writes no PR comment and preserves the command exit code. It cannot
run if checkout failed, the runner disappeared or a job was cancelled before starting. Use the
final reporter for those cases and for evidence from other jobs and previous attempts.

## Comment lifecycle

- The first actionable failure creates the comment. The same comment updates as jobs finish.
- **Tests passed, waiting for dependency preparation** appears after CI Gate has validated all
  required job outcomes, including selected skips, and started checking the write result.
  The comment links the current preparation run and names active platform lanes when available.
  A failed or cancelled lane takes priority even while its companions are running.
  The required gate still waits for valid proof.
- A new commit or run attempt replaces obsolete failure details with a pending state when the
  completion reporter observes the replacement run. This is not necessarily immediate at the instant
  someone pushes or requests a rerun.
- A completed partial rerun retains genuinely unresolved jobs that were not rerun, explicitly
  labelled with their earlier attempt. Retried jobs replace their previous executions.
- Success replaces the failure report with a compact success message. A skipped run is labelled
  skipped, not passed. Cancellation and timeout are not presented as failed test assertions.
- Ordinary running and success states do not create comments.
  Unchanged bodies are not patched, and only this workflow's GitHub Actions bot marker is reused.

Writers are serialized by repository and PR, without cancelling an active reconciliation. Completion
events are wake-ups: a delayed old completion reconciles the **current** PR head and latest original
CI run, not its event payload. Rerunning an older run on the same commit does not supersede a newer run.
The current head/run/attempt is checked again immediately before writing and after publication.
GitHub does not provide an atomic comment-write/head comparison; a head change during a write is
corrected by subsequent reconciliation rather than a strict zero-staleness guarantee.

## Recovery from your terminal

For an open branch in this repository, copy the entire **From your terminal** block from
the PR diagnosis into a shell with an authenticated GitHub CLI. It includes the repository,
so your local checkout can stay on another branch. Review the diagnosis and branch first.
The first two commands check the live PR, branch, SHA and completed CI attempt. If either
check fails, the shell stops. Reload the comment. The check and dispatch are separate
requests, so avoid pushing to the branch while dispatching.

| Evidence | Suggested action |
|---|---|
| First transient failure, such as a Maven rate limit | Retry failed jobs in the original run after the service recovers. |
| Single interrupted job without a runner | Check [Mac recovery](#unassigned-macos-runners) first. Use the job-specific fallback only after confirming the cause and checking for a new attempt. |
| Missing dependency entry or missing required write | Review the artifacts first. Run Regenerate Verification Metadata in write mode on the PR branch. |
| Changed dependency coordinates | Find the [graph review](dependabot-updates.md#accepting-an-intentional-coordinate-change) for this SHA. Approval is separate. |
| Spotless violations | Run Format Fix on the PR branch and review its output. |
| Failed CI on an outdated auto-merge PR | If master contains the fix, use the [targeted refresh](automatic-pr-updates.md#when-master-contains-the-fix). |

The reporter never dispatches these commands. Ambiguous verification errors, policy changes
and checksum mismatches require investigation. Test failures still include local reproduction
commands. The CLI block is omitted on forks, incomplete evidence and unsupported branch names.
Manual dispatch of `ci.yml` is reserved for master. PR retries use their existing run.

## Relevant evidence

The report groups failures by job and identifies the failed **step**. For example, a coverage-floor
failure in the Unit Tests lane recommends `make coverage-check` and links coverage reports; an
Apple native compile, framework-link or simulator-test failure recommends the corresponding `make
ios-*` target and links native test reports when available. It never creates instrumented or
screenshot failure sections. `CI Gate` is shown as a consequence
when another job failed, but a standalone gate failure remains visible.

When Gradle reports an HTTP 429 immediately after a failed Maven Central request, the comment
identifies the rate limit. Check for additional failures before retrying an affected job once.
Dependency verification errors take precedence. A cancelled job with an empty step list gets
separate guidance because the job data alone cannot explain the cancellation.

### Trace a recurring Maven Central rate limit

Open the failed step on the original attempt. Record the job URL, Gradle configuration,
dependency coordinates and request host. A failure during plugin resolution can stop a test
job before it runs a single test. Check the log for separate assertion failures.

When `BB_KOTLIN_PLUGIN_MIRROR=true`, the build that requested the dependency matters.

- [Root plugin resolution](../settings.gradle.kts) tries Maven Central before Google's mirror.
  Only the Kotlin serialization plugin marker can use that fallback.
  The [convention build](../build-logic/convention/build.gradle.kts) supplies the Compose
  compiler and KSP implementations directly. Hosts apply the unversioned Compose compiler ID.
  Room, catalog and screenshot conventions apply KSP by ID. Root plugin repositories exclude
  both redundant markers so a warm cache cannot mask a new lookup.
- [Build logic](../build-logic/settings.gradle.kts) tries the mirror before Maven Central
  for the plugin classpath. Its ordinary dependency repositories have a separate declaration.

Compare the requested path with the configured repositories before widening mirror coverage.
For a checksum mismatch, inspect the source of the metadata. Keep verification enabled.

Only artifacts relevant to failed steps are linked. Available JUnit reports supply bounded exact
class/test identifiers and failure details. Build/setup errors and missing reports link to the
failed job log without guessing a test assertion or claiming that comparison images exist.
Recognizable error excerpts come from the failed step's time window in its job log. The CI run
still provides access to all logs and artifacts. JUnit and failure artifacts expire after seven days;
Gradle profiles and impact reports expire after fourteen days.

Artifacts have no run-attempt field. A report is accepted only when its creation timestamp falls
inside its known producer job's execution window. Earlier-attempt carried-forward failures retain
their original job link, not recycled exact diagnostics. Ambiguous, expired, oversized, malformed,
or unavailable evidence cannot hide the known job failure. Archives are bounded and only JUnit
XML is extracted; absolute paths, traversal, and symlinks are rejected.

Screenshot Step Summaries retain the recording command for reviewed visual changes:

```bash
gh workflow run record_screenshots.yml --ref <branch> -f modules='<affected modules>'
```

The PR comment recommends verification first, not blindly recording new goldens to fix any failure.

## Timing, provenance and failure evidence

Lane timing summaries are two different kinds of evidence:

- GitHub job start/end timestamps measure the parallel critical path and approximate runner work
  when summed across jobs. They include setup, teardown and artifact upload.
- The JSON records produced by `render-phase-timings.py` measure named commands inside a lane and
  carry the repository, run, attempt, job and commit identity from the GitHub environment. They
  exclude setup and uploads unless those are explicitly wrapped as phases.

The Web and Screenshot lanes publish these records alongside their existing reports. Unit, Web,
Screenshot, Instrumented and Native jobs have explicit ceilings with room above the observed
successful durations. A timeout or cancellation remains a failed/incomplete CI result; it is never
converted into a test assertion diagnosis.

The Web smoke accepts `WEB_SMOKE_ARTIFACT_DIR` only in CI. On a failed page check it writes one
bounded PNG and a JSON summary with sanitized error text and origin-only request metadata. Failure
evidence is supplemental: a write or screenshot error cannot replace the original smoke failure,
and an absent artifact does not imply that the distribution passed.

Run-level measurements must compare repeated successful and failed runs before changing lane
ownership. The current evidence shows overlap between Unit's Wasm browser work and the Web lane,
but does not justify splitting or removing a lane; a phase record is not target-coverage proof.

## Measure the Apple Native component cache

Manually dispatch **Measure Apple Link Cache** from the default branch. Its cold and warm jobs use
the same commit, runner class, Xcode, Java and Apple task sequence. Both jobs start with a fresh
Native home and disable Gradle's shared cache and build-output caching. The warm job requires an
exact hit from the existing Native component cache. The workflow uses that cache in read mode.

Use the archived identity, timings, profiles and test XML from both jobs. Compare results only when
both jobs pass on the same image and toolchain and report the same test cases. Include cache
download and copy time when comparing total savings. Use the framework and test-link profiles to
explain any difference in job time. The procedure also applies after a Kotlin or runner upgrade
once a successful default-branch CI run has seeded the new key.

## Runtime and verification

The reporter listens for requested, in-progress and completed runs. It checks every
30 seconds for up to 15 minutes. A pending dependency write extends this window to
45 minutes with one poll per minute after the first 15 minutes. The reporting job
times out at 50 minutes. At the deadline the comment marks live reporting as paused.
Completion events reconcile the latest state. One extra poll lets final metadata settle.

Jobs, runs, artifacts, and comments are paginated. Partial-rerun reconciliation assumes the current
CI job display names are unique; a future matrix must keep its expanded names unique too.

Run `make ci-report-test` for parser, renderer, publisher, and mocked lifecycle regressions. The
always-run formatting lane runs the same target. These tests do not post real comments. Live
workflow event/permission behavior must be checked after the trusted code reaches the default
branch; the reporter remains best-effort and cannot change the original `CI Gate` result.

## Test impact observations

PR runs attach `ci-impact-shadow` with conservative candidate tasks and the Gradle module graph.
The `ci-impact-work` artifact and CI Gate summary compare those candidates with the unit,
screenshot, and managed-device task profiles from the same run, attempt, and checkout. A skipped
lane or a report from an earlier retry is unavailable evidence. Failed or malformed profiles do not
become zero-cost measurements.

The report groups concrete test tasks by the owners of configured verification tasks. This includes
the device tasks underneath managed-device aggregates and the JVM task underneath Paparazzi
verification. It separates executed test work in candidate owners, work outside those owners,
unmapped test work, and other task work. Cached/skipped work and unobserved configured owners remain
explicit in the JSON. Profiles retain each invocation, including repeat execution across root-build
commands. The separate build-logic test invocation stays full and outside this measurement.

These are sums of task durations, including parallel work. They cannot estimate wall-clock savings
or authorize skipped tests. Coverage, architecture, tablet journeys, release smoke, and shared
compilation/setup retain their full scope. Narrower execution still needs omission probes and a
separate decision under ADR 0008.

## Unassigned macOS runners

**Retry unassigned Mac** waits five minutes after detecting a single unassigned Native or
Desktop job on a failed first attempt. The only other failure must be CI Gate. GitHub must
report cancellation, runner ID zero, no steps, the `macos-15` label and both the hosted
acquisition and arm64 capacity annotations. The workflow loads trusted default-branch code
and rechecks eligibility after the wait.

- A push must still be the tip of master.
- A PR must be human-authored, open, ready for review and in this repository. It must
  target master and include its current tip both before and after the wait. Bot authors
  and `dependabot/` branches get no automatic Mac retry, even after a human push.
  Recovery requires one associated PR and exactly one ordinary PR CI run for its head SHA.
  Any other run for that SHA, new commit, manual rerun, additional annotation or failure
  outside the gate's job-result check stops recovery.
- All PR recovery jobs share one [concurrency group](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/control-workflow-concurrency).
  Only one can wait out the five-minute delay at a time. A new check can replace a pending
  recovery check, leaving that PR for manual review. This limits automatic requests to
  one per five minutes. It does not cancel ordinary CI, stop already requested retries
  from overlapping, or throttle master recovery.
- The [job rerun endpoint](https://docs.github.com/en/rest/actions/workflow-runs#re-run-a-job-from-a-workflow-run)
  retries only the missed job and its dependents. Check the recovery summary for the original
  run, attempt and job ID. Branch protection still requires a passing gate. The final status
  check and retry request are separate API calls, so avoid racing the workflow manually.

After a second miss, inspect the job annotations before using the guarded fallback in the
PR diagnosis. A retired image requires a workflow change. Test failures, dependency errors,
runner shutdowns after assignment and simultaneous misses stay manual. JDK setup and
dependency preparation keep their own recovery rules. Post-merge reuse still requires
[verified evidence for the exact tree](adr/0008-per-lane-ci-test-selection.md).

The CI PR Diagnosis workflow publishes a read-only Mac timing table in its run
summary for completed CI runs, including master. To reconstruct a report locally,
run `python3 .github/scripts/report_mac_timing.py OWNER/REPO RUN_ID ATTEMPT`
with authenticated GitHub CLI access. Use the last attempt to include all earlier
requests. Skips and copied results are excluded. Wait measures creation to start,
or creation to confirmed allocation failure. Execution measures start to completion
on an assigned runner. Recovery includes time between attempts, including manual
delay, from the first confirmed miss until that lane passes in the same run.

[ADR 0020](adr/0020-apple-runner-capacity.md) compares one and two dedicated
workers and defines when to revisit hosted capacity.

## Local CI reliability report

Run `make ci-reliability` with an authenticated GitHub CLI. It reads completed
CI runs, jobs, annotations, PR associations and Android Lint logs. It does not
dispatch jobs. The default window begins with the first master push after ADR
0020. To compare PR cache behavior after a change, use a UTC start time such as
`python3 .github/scripts/ci_reliability.py --since 2026-12-26T18:30:53Z`.
The first 20 Mac requests stay anchored to the rollout across all CI events.
Pending runs can change the provisional result. Escalation is manual.

Each PR push counts once for first-attempt gate reliability. Gate timings use
the earliest green first attempt per distinct PR that passed all five main
lanes, measured from run creation to gate completion. Desktop packaging is
optional. Cache rates exclude unknowns, including unavailable logs. Native
counts applied components and Lint uses the Gradle dependency archive summary.
Compare restore medians on hits only. Mac wait and execution percentiles use
assigned first requests only. Confirmed allocation misses appear separately.

## Advisory workflow review

Run `zizmor --offline --format json .github/` from the repository root.
With zizmor 1.32.0, the archive at `1af745b7` (#520) reproduced the 13 original
findings. All 13 remained at `b4a68c8b`, alongside 14 newer findings. This review
leaves 23 advisory findings without suppressions. The offline scan covers local
workflow configuration. It does not check remote vulnerability data.

| Finding | At #520 | Before review | Remaining | Disposition |
|---|---:|---:|---:|---|
| `artipacked` | 6 | 6 | 2 | Removed persisted checkout credentials in Gitleaks version checks, health reports, weekly compatibility and Dependency API Compatibility. The API job authenticates only the base fetch. CI Writeback and the branch updater still need a push key on trusted code. Keep their artifacts and checkouts isolated. |
| `bot-conditions` | 1 | 1 | 1 | The actor warning persists. Both actor and PR author must match the GitHub.com Dependabot numeric ID. Also require a bot account, same repository, default base and the existing Gradle patch/minor metadata. An actor match alone cannot authorize auto-merge. |
| `dangerous-triggers` | 3 | 4 | 4 | CI reporting, writeback, Mac recovery and branch updates intentionally handle workflow completions with trusted default-branch code. Treat source runs, logs and artifacts as untrusted data. Never execute PR code in a privileged consumer. |
| `self-repository` | 3 | 16 | 16 | Local setup actions and reusable workflows intentionally follow the revision under test. Review these calls with their callers. Keep PR-controlled code outside privileged publication steps. |

Revisit the accepted findings when checkout refs, permissions, credentials, artifact
handling or publication paths change. The scanner remains advisory.
