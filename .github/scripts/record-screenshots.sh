#!/usr/bin/env bash
set -euo pipefail

record_all="${RECORD_ALL:-false}"
use_clean="${USE_CLEAN:-false}"
modules="${MODULES:-}"
dependency_verification="${DEPENDENCY_VERIFICATION:-strict}"

case "$dependency_verification" in
  strict|off) ;;
  *) printf 'ERROR: invalid dependency verification mode: %s\n' "$dependency_verification" >&2; exit 2 ;;
esac

if [[ "$record_all" == "true" ]]; then
  if [[ "$use_clean" == "true" ]]; then
    gradle_args=(cleanRecordPaparazziDebug)
  else
    gradle_args=(recordPaparazziDebug)
  fi
  if [[ "$dependency_verification" == "off" ]]; then
    gradle_args+=(--dependency-verification off)
  fi
  exec ./gradlew "${gradle_args[@]}"
fi

if [[ -z "$modules" ]]; then
  printf 'ERROR: set RECORD_ALL=true or provide MODULES.\n' >&2
  exit 2
fi

# Build an argv array so module input cannot become shell syntax or be split unexpectedly.
gradle_args=()
for module in $modules; do
  if [[ ! "$module" =~ ^:[A-Za-z0-9_-]+(:[A-Za-z0-9_-]+)*$ ]]; then
    printf 'ERROR: invalid Gradle module path: %s\n' "$module" >&2
    exit 2
  fi
  if [[ "$use_clean" == "true" ]]; then
    gradle_args+=("${module}:clean")
  fi
  gradle_args+=("${module}:recordPaparazziDebug")
done

if [[ "$dependency_verification" == "off" ]]; then
  gradle_args+=(--dependency-verification off)
fi
printf 'Running command: ./gradlew'
printf ' %q' "${gradle_args[@]}"
printf '\n'
exec ./gradlew "${gradle_args[@]}"
