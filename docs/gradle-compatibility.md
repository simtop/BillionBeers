# Gradle compatibility inventory

The project treats Gradle warnings as an inventory, not as noise. Run:

```text
./gradlew help --no-configuration-cache --warning-mode all --console=plain
```

## Current status

On 2026-12-11, the supported wrapper is Gradle 9.9.2. The warning check was confirmed with
`./gradlew help --no-configuration-cache --warning-mode all --console=plain` on JDK 25. The five
repository-owned source-set declarations use `getByName(...)`; no project-owned delegated-property
deprecation remains in that run.

The compatibility workflow reports only top-level Gradle `--warning-mode all` deprecation headers.
Kotlin compiler diagnostics (`w:` lines) are a separate inventory. The parser preserves header line
numbers, excludes the stacktrace hint and fails closed on unknown headers, unreadable input or parser
errors. The monthly workflow retains the help, convention-test and compatibility-probe logs
separately, then checks their combined log.

The remaining allowlisted headers were traced on the supported wrapper with
`-Dorg.gradle.deprecation.trace=true`, or were reproduced in the wider configuration run:

| Warning | Verified owner(s) | Removal trigger |
|---|---|---|
| `Configuration.setVisible(boolean)` | Android Gradle Plugin, Detekt Gradle plugin and Compose Hot Reload plugin | Remove this exception when the affected plugin versions stop calling the deprecated API; confirm with a traced full configuration run. |
| `ReportingExtension.file(String)` | Detekt Gradle plugin | Remove when a Detekt release stops calling this deprecated Gradle API; verify with `--warning-mode all`. |
| Project-object dependency notation | AndroidX Baseline Profile Gradle plugin (`baselineProfile { from(...) }`) | Replace with its path/Provider overload when AndroidX publishes one, then remove the exception. |
| `KotlinNativeBundleArtifactsTypes` as an attribute value | Kotlin Gradle Plugin 2.0.0–2.4.x | Upgrade to KGP 2.5.0 or later and confirm the warning disappears. |
| `HotReloadUsageType` as an attribute value | Compose Hot Reload plugin | Remove when the plugin uses an allowed Gradle attribute value type; confirm in the compatibility workflow. |

Metro's IDE-support/Delicate API notices and the Java `URL(String)` notice in the unused-dependency
scanner are compiler warnings, not Gradle deprecations. They remain separately owned: update the
Metro opt-in when its API changes, and migrate the scanner to `URI`/`HttpClient` when its minimum
JDK and network behavior are deliberately revisited.

Update this inventory with any relevant Gradle, AGP, Detekt, AndroidX, Kotlin or Compose plugin
upgrade. A clean warning report is a release criterion for moving to Gradle 10, not a reason to
suppress warnings.

## AGP/Kotlin compatibility properties

`gradle.properties` retains five AGP/Kotlin compatibility settings while the project moves through
the AGP 9 migration: two built-in-Kotlin coexistence suppressions, `android.uniquePackageNames=false`,
`android.dependency.useConstraints=false` and `android.r8.strictFullModeForKeepRules=false`. Each
comment names the owning tool and the behavior that must be exercised before removing it.

Run the reproducible removal probe with:

```text
make check-gradle-compatibility-flags
```

The probe copies the checkout to a temporary directory, removes one logical exception at a time,
and exercises the relevant behavior: full-graph configuration, debug assembly, release dependency
resolution or minified release-smoke assembly. A passing probe demonstrates build compatibility on
the current toolchain; it does not by itself approve a changed dependency graph or prove every
future Kotlin/AGP combination. The monthly forward-compatibility workflow runs the same probe with
both the supported wrapper and Gradle nightly.

## Automated forward-compatibility check

`.github/workflows/weekly-build-tool-compat.yml` runs monthly and on demand. Each matrix lane
configures the full project, runs convention-plugin contract tests, and exercises the compatibility
flag removal probe. It preserves those phase logs separately and checks their combined output. The
nightly lane is intentionally outside the required PR gate: it is an early signal for Gradle/AGP
changes, not a claim that nightly is a supported release. All invocations use strict dependency
verification and `--warning-mode all`; `scripts/check-gradle-warnings.sh` fails on new Gradle
deprecation headers while allowing only the upstream warnings listed above.
