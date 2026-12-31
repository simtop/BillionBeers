# Dependency updates and Android binary linkage

The `Dependency API Compatibility` CI job checks whether a dependency update removes or changes
a binary symbol referenced by the Android release graph. The graph includes `:app`, both on-demand
features, generated classes such as serializers, and precompiled runtime dependencies.
The base app and each feature retain separate before and after runtime classpaths. Their resolved
versions can differ, so the checker evaluates every context instead of combining conflicting versions.

Japicmp compares the complete before and after library APIs. Its report includes internal and
experimental APIs. The diagnostic Japicmp run receives Android's boot classpath and ignores missing classes
because public SDK stubs omit some framework types. The bytecode gate independently checks
resolution and reports incomplete comparisons.

`CheckDependencyLinkage.java` reads the candidate consumers' bytecode without executing it. For
references into a changed library or its subclasses, the checker compares resolution against the
base and candidate runtime graphs. A symbol that resolved in the base graph and fails in the
candidate graph blocks CI. An unused removal stays in the Japicmp report without blocking CI.
An internal API reference receives the same check as a stable API reference.
The checker also compares references introduced by an updated dependency with that dependency's
old bytecode. A newly introduced unresolved reference blocks CI even when its target library did
not change, such as an update that requires a method absent from a pinned transitive dependency.

## Source delivery

BillionBeers includes the [JVM Linkage Radar engine](../.github/scripts/dependency-linkage/CheckDependencyLinkage.java)
from revision `a62269c09e417469c8daf958ff5126309f7dfa81` under the same [MIT license](../LICENSE).
This is the comparison code originally extracted from BillionBeers. The
[local launcher](../.github/scripts/dependency-linkage/Run.java) uses JDK 23 source-file
launching and Javassist from the existing checksum-pinned Japicmp archive. A public
checkout needs no other repository, package credentials or additional JAR.

The Android collector, AAR extraction, per-context manifests and Japicmp reports stay
in this repository. To upgrade the engine, review the source diff and update the
revision here and the source checksum in `test-check-dependency-api.py` together.
Run `make dependency-api-test` and replay historical app and split manifests with both
versions. Compare exit status and both TSV reports, including a used removal and an
incomplete hierarchy. Keep a separate output directory per version and context.

## JVM input contract

Run one comparison per runtime context. The Android adapter in `.github/scripts/check-dependency-api.py`
reads the resolved artifact and consumer exports, extracts AAR bytecode and writes
`linkage-inputs.tsv`. The Java checker needs only that manifest, the listed files and the
pinned Japicmp archive. To replay a comparison from the same working directory, use

```sh
java --class-path "$JAPICMP" .github/scripts/dependency-linkage/Run.java \
  "$CONTEXT/reports/linkage-inputs.tsv" "$CONTEXT/reports/linkage-risks.tsv"
```

Set `CONTEXT` to one exported module directory. Keep a separate report directory per
context because the checker writes `referenced-apis.tsv` beside the risk report.

Each UTF-8 line has three nonblank fields separated by literal tabs, without a header,
quoting or escaping. Paths identify existing JARs or compiled class directories. Spaces
are preserved. Relative paths resolve from the working directory of the command, even
when the manifest is in a subdirectory. Archived paths alone cannot reproduce a build.

| Role | Origin label | Purpose |
|---|---|---|
| `old` | Base dependency coordinate | Resolve references before the update |
| `new` | Candidate dependency coordinate | Resolve after the update and scan candidate bytecode |
| `changed` | Corresponding dependency coordinate | Mark classes affected by a change without adding a classpath entry |
| `platform` | Platform name | Supply shared platform classes to both sides |
| `project` | Project or module name | Scan candidate project outputs and count coverage per label |
| `consumer` | Scope or module name | Supply additional compiled consumers, excluding copies of external classes |

The producer marks both available versions of each changed dependency. Additions and
removals have only one side. The checker trusts these markers. Android requires platform
inputs. Standalone JVM fixtures can rely on the JDK platform loader alone.

Each side searches its external entries in manifest order, then platform entries, then
project and consumer entries in their combined order, then the JDK platform loader.
The Android adapter sorts external artifacts by side and coordinate and keeps the
collector order for local and platform inputs. A scoped copy cannot replace an external
class missing from one side. Scanning visits candidate dependencies first, followed by
project outputs and additional consumers. The first scanned definition of a binary name
supplies both the bytecode and the origin in `origin!class` diagnostics.

At least one project label is required and each must contribute compiled classes across
its rows. Unknown roles, malformed rows and missing files fail with status 2. A missing
comparison hierarchy also takes precedence over any reported regressions.

## Findings and reports

CI archives `dependency-api-and-linkage` with these reports for each module context:

- Library Markdown and XML reports list the binary API changes found by Japicmp.
- `referenced-apis.tsv` identifies the consuming class, referenced symbol, and resolution result
  for references into changed class hierarchies and references made by updated dependencies.
  External consumers include their dependency coordinates.
- `linkage-risks.tsv` lists regressions and incomplete hierarchy comparisons.
- `linkage-inputs.tsv` records the resolved artifacts, compiled consumers, and platform classpath.

The checker detects removed classes, methods, constructors, and fields. It also checks changes to
static linkage, visibility, class or interface kind, final superclasses and overridden methods,
and new abstract requirements on concrete consumers. Method matching includes the JVM descriptor,
so a retained overload does not conceal a removed overload. Inherited members are resolved through
the class hierarchy. References in descriptors and method handles are included.

The checker flags a class that becomes abstract when consumer bytecode instantiates it through
`new` or a constructor method handle. A type in a signature, an array element type, or a call to
a superclass constructor can still refer to an abstract class.

Exit code `0` means no observed linkage regression. Exit code `1` means a consumer has a linkage
risk. Exit code `2` means analysis could not complete, including missing inputs or an unresolved
hierarchy needed to decide a regression. Missing compiled consumers never produce a green result.

## Scope and limits

A bytecode reference establishes a possible dependency, not whether a user executes that path.
The checker scans all classes in the release inputs. It can therefore report a reference that R8
would remove, or a dependency's optional integration that the app does not use.

The comparison does not follow class names or method names assembled through reflection, native
code, downloaded code, or service configuration. It does not establish compatibility of JSON data,
network behavior, persisted data, or Kotlin metadata. Android Lint and behavior tests retain those
responsibilities where applicable. Apple and Wasm tests cover their separate targets.

The baseline comparison reports newly introduced linkage problems. An unchanged reference unresolved
in both graphs is recorded without being attributed to the update. This check is
not a complete JVM verifier or a proof that every runtime path is crash-free.

## Local commands

The pinned Japicmp archive and checksum are in `.github/workflows/ci.yml`. With that archive
available locally, run:

```sh
make dependency-api-test JAPICMP=/absolute/path/to/japicmp.jar
make dependency-api-graphs BASE_SHA=origin/master
make dependency-api-inputs
make dependency-api-check JAPICMP=/absolute/path/to/japicmp.jar
```

`DEPENDENCY_API_DIR` selects the output directory. Its default is `build/dependency-api`.
Graph export resolves the base revision in a temporary source archive and the candidate in the
current checkout. Each Android module resolves its own release configuration. Consumer export uses
AGP's scoped classes API before dexing and shrinking, so it requires compilation but no signing key.
