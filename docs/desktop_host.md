# Desktop host

The Desktop host is a Compose Multiplatform JVM application backed by the shared repository and
local database. Its tests cover the real data graph and the Desktop icons inside the shared detail
screen: Back has a clickable button label, and Favorite exposes its current action and state.
These Compose renderer assertions do not establish macOS VoiceOver behavior. Run them with:

```shell
make desktop-test
```

## macOS distribution verification

The repository currently claims one packaged Desktop target: **macOS arm64**. Build the unsigned DMG
with:

```shell
make desktop-package
```

Build and structurally verify the application bundle and DMG with:

```shell
make desktop-package-verify
```

The package is produced under `desktop-app/build/compose/binaries/main/dmg/`, and the corresponding
application bundle is under `desktop-app/build/compose/binaries/main/app/BillionBeers.app/`. The
verifier checks the bundle's `Info.plist`, bundle identifier, Mach-O arm64 executable and non-empty
Resources directory. It verifies the DMG with `hdiutil`, mounts it read-only, checks the app inside
the image and detaches the volume.

Run the packaged executable through its deterministic headless CLI path with:

```shell
make desktop-package-smoke
```

The smoke launches the packaged macOS arm64 executable twice from the read-only image. Each run
uses an isolated temporary data directory and stays offline.

1. `--cli` initializes a fresh database and reads an empty catalog.
2. `--favorites` opens a database built from the exported Room 8 schema with one unavailable
   favorite. The launcher must list that favorite. The verifier then reads the same database
   and checks the Room 9 version and identity, both local flags and unset catalog positions.

The verifier removes the temporary data, detaches the image and compares the DMG SHA-256
before and after the checks. Retain the successful log with the tested Git revision and DMG.
Compare the printed digest with `shasum -a 256 <path-to-dmg>` before reusing the result.
A rebuilt DMG needs its own run. The digest identifies the tested bytes and conveys no
developer identity. When the database version advances, update the schema pair and the
preservation checks together.

CI requires this check for changes to the Desktop app or packaging scripts, Gradle configuration
or dependency metadata, Room schemas, database version or migrations, build conventions, the
Makefile, and the CI selector or workflow.
An explicit full CI dispatch from the default branch also runs the check.

This evidence establishes that the declared package can be assembled, has the expected application
structure/resources, and can start its offline CLI path. It does not claim GUI launch or rendering,
live API behavior, network reachability, upgrades beyond the tested fixture, Intel/universal support,
Linux or Windows support, signing, notarization, App Store distribution, or end-user installation. The
package is unsigned and distribution remains local-only until a separate release request defines
signing and hosting ownership.

The verifier's deterministic fixture tests run without a macOS host:

```shell
make desktop-package-test
```

The fixture tests skip Mach-O inspection because they use synthetic files; the real package verifier
keeps that check enabled.
