#!/usr/bin/env bash
# Exercise the migrated AGP defaults with the wrapper or the monthly Gradle nightly.
set -euo pipefail

cd "$(dirname "$0")/.."
gradle_command="${GRADLE_COMMAND:-./gradlew}"

"$gradle_command" \
  --no-configuration-cache \
  --dependency-verification=strict \
  --warning-mode all \
  --console=plain \
  :app:assembleDebug \
  :app:dependencyGuard \
  :app:assembleReleaseSmoke
