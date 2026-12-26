# 0020. Keep hosted Apple Silicon for CI

## Decision

Keep Native and Desktop on GitHub-hosted `macos-15`. Preserve the arm64 simulator,
pinned Xcode 16.4 and iOS 18.5 runtime, arm64 DMG smoke test and required gate.
Use [allocation reporting and bounded recovery](../ci_diagnostics.md#unassigned-macos-runners)
and [exact-tree reuse](0008-per-lane-ci-test-selection.md) before adding capacity.

A single dedicated Mac would serialize independent work. Two isolated workers
are worth testing if misses persist, but paying for idle time and operating a
secure runner pool need a separate decision.

## Evidence

The 25 consecutive BillionBeers CI runs from [50670528936](https://github.com/simtop/BillionBeers/actions/runs/50670528936)
through [51044471869](https://github.com/simtop/BillionBeers/actions/runs/51044471869)
cover a burst of development on December 20–22, 2026. Freeze the sample before
the December 26 recovery. Across 28 first requests, 5 failed to acquire a Mac.
There were 5 further requests and 3 more misses. All 25 assigned jobs passed.
Even the [automatic retry](https://github.com/simtop/BillionBeers/actions/runs/51974821380)
outside this sample encountered [another miss](https://github.com/simtop/BillionBeers/actions/runs/51972311126/job/160699650856).
An extra request cannot guarantee capacity.

| Simulated dedicated workers | Requests that waited | p90 wait | Longest wait | Wait over 15 minutes |
|---|---:|---:|---:|---:|
| 1 | 13/28 | 29m05s | 43m28s | 7 |
| 2 | 5/28 | 3m41s | 7m35s | 0 |

To reproduce the estimate, fetch the Actions jobs with `filter=all` for those
runs, excluding skips and copied results whose start precedes creation. Take
each Native or Desktop first request in creation order, breaking ties by job ID.
Assign it to the earliest free worker, initially idle. Use the successful
execution time for that run and lane, including any later success in the sample.
For the three missing durations substitute the lane median (Native 1,248s,
Desktop 248.5s). Count each request once and use nearest-rank p90. Reversing
the tie order changes p90 to about 27 and 8 minutes respectively.

This models fixed arrivals at hosted execution speeds with no provisioning,
cleanup or downtime. It does not predict sustained demand or measure dedicated
hardware. Faster CPUs could help. Image resets and concurrent cold builds could
increase waits.

## Cost and trust boundaries

- [Standard hosted compute](https://docs.github.com/en/actions/concepts/billing-and-usage)
  is free for this public repository. [Larger runners](https://docs.github.com/en/actions/concepts/runners/larger-runners)
  require an eligible organization or enterprise. This repository is user-owned.
  At the [listed arm64 XL rate](https://docs.github.com/en/billing/reference/actions-runner-pricing)
  of USD 0.102 per minute, the 25 successful jobs would cost about USD 41 at
  unchanged durations (402 minutes rounding each job up). This is a comparison
  for the sample only. A larger hosted machine offers no measured queue improvement here.
- [EC2 Mac](https://aws.amazon.com/ec2/instance-types/mac/) requires at least
  24 hours per allocated host. Two hosts would require at least 48 billed host-hours
  per allocation, plus storage, networking and maintenance. Obtain a regional quote
  before any pilot. Include spare capacity and operator time for owned hardware.
- [GitHub warns against self-hosting public repository jobs](https://docs.github.com/en/actions/how-tos/manage-runners/self-hosted-runners/add-runners).
  Keep PR code off persistent hosts and developer machines. Any pilot should use a
  separate private control plane restricted to approved master revisions, fresh
  single-job environments, isolated networking and no signing credentials or shared
  writable state. A master-only pool will leave PR allocation risk in place.

## Revisit

Track the next 20 first Mac requests after rollout, including failed allocations.
If more than one has a confirmed capacity miss, send job IDs and timestamps to
GitHub Support and request a costed two-worker proposal. Before changing routing,
require an approved budget and isolation review, equivalent simulator and DMG
evidence, and a matched trial showing lower p90 wait and fewer allocation failures.
Retain the hosted path for rollback. Never count an unassigned job as a pass.
