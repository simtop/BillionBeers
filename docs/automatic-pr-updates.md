# Automatic PR branch updates

Enable GitHub auto-merge on a reviewed PR when it is ready to land. The
`Update ready PR branches` workflow keeps open, non-draft PR branches in this repository up to date
with `master` while auto-merge is enabled. Disable auto-merge to opt out of future updates.
Fork branches require manual updates because the repository write key cannot push to a fork.

The updater runs on pushes to `master`, after `BillionBeers CI` completes, and approximately every
ten minutes. GitHub can delay scheduled runs. For an immediate retry, dispatch it from `master`:

```bash
gh workflow run update-ready-prs.yml --ref master
```

Automatic refresh requires the latest pull request CI run and its CI Gate to
pass on the current head. Required dependency preparation must have a validated
write result for that head. Active, failed, cancelled, skipped or missing evidence
pauses the update. The updater checks again before pushing. If a failure was
transient, retry the affected job on the same commit using the [PR diagnosis](ci_diagnostics.md#recovery-from-your-terminal).
For a code failure, push a fix and let fresh CI run.

### When master contains the fix

After reviewing the fix on master, a maintainer can refresh one eligible PR
whose completed CI failed. Copy the full SHA you inspected from the PR. For
example, substitute the reviewed values in this command.

```sh
gh workflow run update-ready-prs.yml --repo simtop/BillionBeers --ref master \
  -f pr_number=123 -f expected_head=0123456789abcdef0123456789abcdef01234567
```

Supply both inputs for this operation. A partial input or stale head fails the
request. The workflow runs trusted master code and restricts updates to that PR.
The exception applies only to a CI failure. The PR must still have auto-merge
enabled, no active workflows, valid preparation if required, and no conflicts.
A successful update starts fresh required checks. A dispatch without inputs
uses the normal automatic rules across eligible PRs.

### Master CI fallback

The deploy-key push that updates a PR branch starts PR CI. GitHub suppresses workflow runs caused
by `GITHUB_TOKEN` pushes, including the bot's later merge into `master`. The updater skips its
CI fallback on a `master` push because that same push starts ordinary `BillionBeers CI`; it still
updates eligible branches during that run. This avoids dispatching a duplicate when GitHub has not
yet listed the push-triggered run. On a schedule, after the `BillionBeers CI` workflow completes,
or on untargeted manual dispatch, the updater checks for a CI run on the exact current `master` revision and
dispatches one on `master` only when none exists. This fallback restores post-merge CI suppressed
by the bot's `GITHUB_TOKEN` push. A run for an older revision does not count, and the updater
checks that master has not advanced before dispatching. Existing queued, running, successful, or
failed runs all count, so a failed CI run is reported by CI and is not automatically retried.
Branch updates continue independently of this fallback. Manual CI dispatches on other refs fail the
required `CI Gate`, because dependency preparation is only available for pull request events.

Updates use merge commits and preserve existing history. Existing commit IDs remain stable for collaborators;
pull the remote branch before continuing local work. An explicit expected-head lease rejects a concurrent
head change, including a rewind or branch deletion. Every accepted push is a fast-forward,
and merge conflicts require manual resolution. The workflow run summary reports updates, conflicts
and deferred branches. Running or queued CI and dependency preparation on the current head defer
an update until a later run, rather than interrupting that work.

Only trusted default-branch updater code executes with the existing
`VERIFICATION_METADATA_DEPLOY_KEY`. Git calculates a merge tree and creates a commit without
checking out or running PR code. The deploy-key push triggers fresh PR CI, unlike an ordinary
`GITHUB_TOKEN` push. Conflicting merges require manual resolution. The updater preserves branch history;
GitHub retains responsibility for enabling auto-merge, its selected merge method, and landing.

Strict branch protection still requires an up-to-date branch and successful `CI Gate`. GitHub
auto-merge lands the PR after requirements pass. Select squash when enabling auto-merge to land
one commit per PR without its branch-update commits in `master` history. Library/build changes
usually require all test lanes again; merge updates only allow earlier successful results to be
reused where the existing CI filter proves a lane is unaffected.

This is a branch updater, not a merge queue or custom merge sequencer. It does not guarantee a
single CI run or serialize dependency preparations. Preparation retains its existing concurrency
and exact-head approval rules; a changed head requires fresh evidence and any coordinate approval
must be reviewed again. See [monthly dependency updates](dependabot-updates.md).
