---
name: new-dev-app
description: Generate or finish a standalone Android dev app for a regular BillionBeers feature.
metadata:
  keywords:
    - android
    - dev-app
    - module template
    - billionbeers
---

## Choose the host

Check for an existing `app-dev-<feature>` first. Use it in place and preserve any
local edits. Gradle discovers modules from build scripts. Leave settings alone.

For a new host, run `make new-dev-app FEATURE=favorites PASCAL=Favorites` from the
root, substituting the lowercase suffix and class prefix. The default project is
`:feature:<feature>`. Set `GRADLE_PATH` to target another regular Android feature.
For dynamic features use `make install` on the base app as described in ADR 0004.

## Finish the selected recipe

- `:feature:favorites` generates a complete screen, Metro graph and seeded
  repository. Follow the generated README to exercise populated and empty states.
- Other regular features produce a manual scaffold. Inspect the screen signature,
  ViewModel constructor and navigation callbacks. In `di/DevFakesModule.kt` provide
  each repository from its sibling fakes module with `@Provides` and
  `@SingleIn(AppScope::class)`. Share mutable state across related bindings.
  Wire the real screen in `MainActivity.kt` and document the fixtures in the README.
  Add only required dependencies. Keep production data and sibling features out.
- When adding a recipe, update `scripts/test_new_dev_app.py` and run
  `make new-dev-app-test`. Generate in a scratch directory to compare existing hosts.

## Verify

Run `make build MODULE=:app-dev-favorites`, substituting the actual host.
Assembly checks resource linking and packaging. Run the feature tests,
`make konsist` and `make architecture-policy`. Install with
`make install MODULE=:app-dev-favorites` and check offline startup and restart
on an available emulator. Report device limitations separately.
