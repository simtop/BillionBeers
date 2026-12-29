# Kotlin Multiplatform support matrix

This document records the evidence currently available for each host. Compilation, test execution,
host rendering, packaging, and release distribution are separate claims; one does not imply the others.

## Current target evidence

| Target | Current evidence | Claim boundary |
|---|---|---|
| Android | The T9.1 audit executed `make test`, formatting, lint, architecture/static, Paparazzi, managed-device, minified `releaseSmoke` and dependency-guard gates. The Paparazzi run produced an eight-module, 275-row executed inventory. | Android remains the primary released target. The evidence is managed-emulator and local minified-release proof; physical-device breadth, manual accessibility, signing, Play distribution, upgrade/rollback and other release operations remain unclaimed. See [Android release evidence](android_release_evidence.md). |
| Desktop | The macOS arm64 verifier mounts the DMG read-only and launches the packaged CLI against a fresh catalog and a Room 8 favorite. It checks the Room 9 upgrade and local flags, then reports the tested DMG SHA-256. | Local, unsigned, offline CLI evidence only. GUI behavior, full application upgrades, other platforms, Developer ID signing, notarization and distribution remain unverified. See [Desktop host](desktop_host.md). |
| iOS | Shared framework, unsigned Xcode simulator host build, simulator lifecycle/URL-routing tests, and an exact simulator evidence packet containing the tested app and required native JUnit reports pass through the documented iOS sequence. | Simulator-host and framework evidence only. The packet identifies unsigned arm64 simulator bytes; physical-device signing, VoiceOver/manual accessibility, distribution, network image loading, upgrades and App Store delivery are not claimed. See [iOS host](ios_host.md). |
| Web | Wasm browser tests, IndexedDB/runtime behavior, hash-route tests, production static-distribution verification, and a success-only exact-output release-confidence packet pass through `make web-verify`. | Chromium-compatible browser and local static-output evidence only. The packet identifies the tested files with hashes and a deterministic tree digest; it does not claim Safari/Firefox, deployed-host headers/cache behavior, upstream CDN image loading, GitHub Pages proxy behavior, signing, upgrade/rollback, or broad Web release readiness. See [Web host](web_host.md) and [ADR 0017](adr/0017-web-image-delivery.md). |

## Shared behavior and verification boundaries

The shared product scope is catalog, paging, search, browse/detail, favorites, availability,
saved filters, and onboarding. `:shared:presentation` owns introduction IDs, completion state,
the store interface, and the welcome host. Android retains its resource/system-Back adapter;
the other hosts use the shared welcome flow and favorite hint through `:shared:app`.

Completion remains local to each installation or browser origin. Android keeps the existing
`onboarding` SharedPreferences file and `completed_introduction_ids` key. Desktop writes
`onboarding.txt` beside its selected database, including `--data-dir`. iOS uses app UserDefaults.
Web uses the `billionbeers.completed_introduction_ids` localStorage preference; beer data stays
in IndexedDB. These small preferences need no catalog schema migration. Browser clearing or
storage denial can remove completion, and no cross-device synchronization is implied.

Welcome waits for the initial preference read. Read failure permits catalog navigation without
hints; write failure keeps completion in memory for the session. Supported external routes bypass
welcome and hints without persisting welcome completion. Android retains its on-demand feature
delivery and native navigation host. For contributor ownership and checks, see the
[durable-feature change guide](durable_feature_changes.md).
Android-only delivery mechanisms remain at the Android edge: Glance widgets, Play dynamic delivery,
split installation and Android component plumbing are not reproduced on other hosts.

The following are separate evidence categories:

- Domain/data contracts and repository behavior are protected by JVM, Android-host, browser and
  target-specific tests where those tests are actually available.
- KMP metadata or target compilation does not prove runtime resources, persistence upgrades or host
  rendering.
- A simulator build does not prove physical-device signing or distribution.
- A static Web bundle does not prove deployment headers, browser support breadth or CDN CORS.
- A Desktop bundle verifier does not prove GUI launch, upgrade compatibility or release signing.

## Bounded follow-up queue

1. Reconcile the exact iOS simulator packet with any separately authorized physical-device/signing
   proof; otherwise keep the iOS release claim partial even when simulator evidence is green.
2. Reconcile the Android evidence record when the managed-device matrix, manual accessibility review
   or release/distribution evidence materially changes; otherwise keep the bounded claim above.
3. Decide the production Web image-delivery owner and mechanism before claiming deployed image support;
   the loopback proxy remains manual-QA-only.
4. Revisit Compose Multiplatform runtime resource loading when `.cvr` assets are staged and executable
   in the relevant host/test runner; do not weaken the Android resource adapter to hide the gap.
5. Keep coverage, test, workflow, catalog and build-cost inventories synchronized with executed tasks;
   do not infer completion from a commit or an aggregate green status alone.

No external deployment, artifact publication, signing operation, app-store submission, or backend
provisioning is authorized by this matrix.
