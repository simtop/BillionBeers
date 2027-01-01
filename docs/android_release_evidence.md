# Android release evidence

Audit date: 2026-09-23
Audit revision: `4979f79912e2a50c2d6c9d58d3ea0fbd93395da6` (`4979f79`)

This record separates executed Android evidence from checks that require a physical device,
release credentials, external distribution, or manual QA. A green Gradle task is not treated as
proof beyond the behavior it actually exercises.

## Executed gates

The following repository wrappers completed successfully on the local macOS arm64 host:

| Area | Command | Evidence inspected |
|---|---|---|
| Unit and repository tests | `make test` | Gradle/JUnit results, including screenshot-enabled unit tests |
| Formatting | `make format` | Spotless verification |
| Static analysis | `make lint` and `make android-lint` | Detekt and Android Lint results |
| Architecture | `make konsist`, `make architecture-policy`, `make check-data-layer-boundary` | Source and resolved project-graph checks |
| Coverage | `make coverage-check` | Repository coverage floor check |
| Screenshots | `make screenshot-verify` | Paparazzi verification and generated inventory below |
| Managed device | `make ui-test-managed` | Managed-device HTML/XML reports under `app/build/reports/androidTests/managedDevice/` |
| Minified release smoke | `make release-smoke` | APK, dynamic-feature APKs, baseline profiles, mapping and hash manifest |
| Runtime dependency policy | `make dependency-guard` | Release runtime dependency guard |

### Screenshot inventory

`make screenshot-verify` writes an executed preview inventory to
`build/reports/paparazzi/inventory/` and checks it against the reviewed baseline in
`config/screenshot-inventory.tsv`. The audited revision had nine module TSV files and 283 rows:

- `com_simtop_billionbeers_core_designsystem.tsv`: 44
- `com_simtop_billionbeers_composefixture_screenshot.tsv`: 1
- `com_simtop_feature_beerbrowse.tsv`: 84
- `com_simtop_feature_beerdetail.tsv`: 40
- `com_simtop_feature_beersearch.tsv`: 46
- `com_simtop_feature_beerslist.tsv`: 50
- `com_simtop_feature_favorites.tsv`: 2
- `com_simtop_feature_savedfilters.tsv`: 6
- `com_simtop_presentation_utils.tsv`: 10

The parameterized runners emit TSV rows during discovery. Verification and inventory updates
require each discovered ID to pass exactly once in fresh JUnit XML from its own module. Full
runs also require the handwritten catalog case. Scoped runs select the owner from `MODULE`.
CI compares every row with the reviewed baseline so a removed preview fails even when the
remaining screenshots still pass.
After reviewing an intentional preview addition or removal, run `make screenshot-inventory-record`
and commit the baseline change with the preview change.

The wrapper passes an absolute inventory directory because Gradle runs each module's unit test
with that module as its working directory. The screenshot convention declares the inventory
property as a test input so changing the output location cannot leave the test task up-to-date.

### Managed-device evidence

`make ui-test-managed` completed against the repository's managed-device lane. The checked lane is
`atdApi35` (Pixel 6, `google_atd`). Reports are under:

- `app/build/reports/androidTests/managedDevice/debug/atdApi35/`
- `app/build/outputs/managed_device_android_test_additional_output/debug/`

This proves the selected managed emulator configuration and its instrumented tests. It does not
prove behavior on every physical device, OEM image, API level, or form factor.

### Minified release-smoke evidence

`make release-smoke` completed the `releaseSmoke` variant and verified these non-empty artifacts:

- `app/build/outputs/apk/releaseSmoke/app-releaseSmoke.apk`
- `app/build/outputs/apk/releaseSmoke/baselineProfiles/0/app-releaseSmoke.dm`
- `app/build/outputs/apk/releaseSmoke/baselineProfiles/1/app-releaseSmoke.dm`
- `app/build/outputs/mapping/releaseSmoke/mapping.txt`
- `feature/beerdetail/build/outputs/apk/releaseSmoke/beerdetail-releaseSmoke.apk`
- `feature/beerbrowse/build/outputs/apk/releaseSmoke/beerbrowse-releaseSmoke.apk`

The verifier wrote `app/build/outputs/release-smoke/manifest.txt`, including SHA-256 hashes and
sizes. The manifest records source revision `4979f79912e2a50c2d6c9d58d3ea0fbd93395da6` and the
`releaseSmoke` variant. The smoke tests cover the local deterministic API, mapped catalog/detail
behavior, dynamic-feature navigation, availability mutation, Room persistence after process kill,
and back navigation.

This is minified local runtime evidence. It is not signing, Play upload, install-from-Play,
rollback, upgrade, or store-review evidence.

## Dependency verification boundary

`make dependency-guard` passed. The repository's dependency-verification metadata and reference
checks were inspected through the existing `verification-metadata-reference` path and CI workflow.
Linux CI remains the complete artifact-coverage lane for regenerating/verifying metadata; a local
macOS metadata check is not treated as a substitute for that platform coverage.

## Remaining checks

These checks were intentionally not claimed as completed by this audit:

- physical Android devices, OEM-specific behavior, and broad API/device matrix coverage;
- TalkBack, hardware keyboard/IME, reduced-motion and manual accessibility QA;
- manual compact-phone, tablet/foldable and font-scale release review;
- signing, Play/App Bundle delivery, staged rollout, upgrade and rollback behavior;
- a clean CI runner's exact SDK/JDK/toolchain environment;
- any release property not exercised by the managed device or minified smoke tests.

The manual accessibility procedure is maintained in
[`accessibility-release-qa.md`](accessibility-release-qa.md). These gaps keep Android's claim
bounded while leaving it as the primary released target.
