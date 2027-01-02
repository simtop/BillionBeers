# Screenshot-led agent QA

Attach a screenshot and describe the problem or expected behavior, for example:

> Use agent-qa to reproduce and fix the clipped button. This is Android, after opening
> Saved filters with increased text size.

The [portable skill](../skills/agent-qa/SKILL.md) directs the agent to inspect the image,
identify candidate screens, inspect their source/navigation/state recipes, reproduce in the
running host, and verify the fix with before/after evidence plus native regression checks.
A screenshot alone may not identify its preceding actions or dynamic data.

## Search current source

```bash
make qa-index
make qa-find QUERY="Saved filters" QA_HOST=android
make qa-find QUERY="Cerveza no disponible" QA_HOST=web
make qa-screen SCREEN=beer-unavailable QA_HOST=web
make qa-screen SCREEN=saved-filters QA_HOST=android
```

`qa-index` writes `build/qa/project.json`. Searches and screen lookups rebuild in memory from
current source, returning JSON without launching an app or executing recipe commands.
The index includes nine screen recipes, source locations/hashes, discovered components,
labels/translations, UI tags and Android route registrations. Undeclared source components
remain searchable without an invented navigation recipe. Search requires every term to match
within one recognition clue, recipe field or source match, and includes matching resource evidence.
Candidates still need confirmation in the live UI.

[qa/project.config.json](../qa/project.config.json) supplies project-specific source globs,
extraction patterns, hosts, owners, recognition clues, entry actions and state recipes.
The generator checks anchors and extracts lexical source facts; it is not a compiler/call graph.
Recipes retain declared scope: `live-app`, `test`, `preview` or `none`. It does not implement a
state-forcing console. For example, Web cold detail links recreate an unavailable-beer state,
Android rename failure uses an instrumented fake, and live mutation-error injection is unavailable.

Read `host_setup` and recipe limits before acting. Android full-app installation must use
`make install` to stage on-demand splits; clearing app data removes staging. On Web,
`#saved-filters` identifies both presets and applied results: apply a preset through the UI
rather than opening that hash directly. Reload intentionally loses the session result token.
A direct detail link may not recreate the original list/back stack or its scroll position.

Keep incident notes, logs and before/after captures under an ignored `build/qa/` directory.
Record actual host/build, state, ordered actions and observed behavior. Use existing native
Make targets for regression checks; `ui-test` supports `UI_TEST_CLASS=class#method` selection.

Android debug builds expose existing network fault, theme, feature-flag and deep-link controls:
long-press the Catalog title, then activate **Open debug drawer**. Drawer swipes are enabled
after that trigger is revealed. Closed drawer controls stay out of keyboard traversal; Back
closes the open drawer. Restore any changed controls before comparing the normal journey.
These controls are Android debug tooling; they do not establish equivalent state forcing on
other hosts. See the [accessibility checklist](accessibility-release-qa.md) for acceptance limits.

The [Web Back pilot](qa-web-back-pilot.md) records a transient glyph reproduction, vector repair
and bounded lookup-to-capture timings. Use Search's `web-back-first-frame` recipe for early-frame
capture; the pilot establishes fewer lookup operations, without claiming an agent speedup.

## Inspect a Compose layout

For a Saved filters report, use the Android CLI on the library target. Choose an exact
function from the list. The wrapper supplies a stable renderer locale and requests both
images and component trees.

```bash
android preview list :feature:savedfilters
make compose-preview MODULE=:feature:savedfilters \
  COMPOSE_PREVIEW_FQN=com.simtop.feature.savedfilters.SavedFiltersScreenKt.SavedFiltersLargeTextPreview \
  COMPOSE_PREVIEW_OUTPUT=build/compose-previews/saved-filters
```

Inspect the English and French PNGs at 320 × 640 dp and double text size. Use the paired
JSON files to trace bounds and semantics to source. Confirm that the command succeeded
and inspect only paths printed by this invocation. Check for placeholder output even if
the files exist. A missing `ComposeViewAdapter` requires UI tooling on the debug classpath.

For the on-demand beer detail module, Android CLI 1.1.17123800 rejects the dynamic feature
target. Use the existing Paparazzi states instead.

```bash
make qa-find QUERY="Mark as Empty" QA_HOST=android
make qa-screen SCREEN=beer-detail QA_HOST=android
make screenshot-verify MODULE=:feature:beerdetail GRADLE_RUNNER=./gradlew
```

Review expanded, collapsed and end-of-scroll captures. A value outside the viewport
can become readable on scroll. A value underneath the action while its label is visible
is an overlap. Keep the approved images unchanged while reproducing a report.

## Verify one reviewed screenshot

Find the exact case in column two of `config/screenshot-inventory.tsv`. Include the provider
index and variant suffix. For the handwritten catalog case use `CASE=simple_text_screenshot`.

```bash
make screenshot-focus MODULE=:feature:savedfilters CASE=SavedFiltersPreview_0
```

Open the new directory printed by the command. Its `result.json` identifies the single
JUnit result, `actual.png` is the current rendering and `expected.png` is a copy of the
reviewed golden. A visual failure exits nonzero and includes Paparazzi's `diff.png`.
Missing evidence or a setup failure can leave an incomplete directory without a result.
For generated previews, read `viewport` in the JSON before drawing conclusions about
layout coverage. It reports the preview request, device preset, incoming Compose root
constraints, density, font scale, Android night mode, locale, layout direction and exported
PNG dimensions. The image can be scaled down. Root values precede overrides inside the
preview. A passing pixel comparison can still have `sizeCheck: mismatch`. A `preset-only`
result means neither axis requested an explicit size.

By default the runner chooses a phone or tablet preset. To test a specific size, use
`@Preview(group = "Exact viewport", widthDp = 800, heightDp = 360)`. Both dimensions
must be positive. Paparazzi keeps the preset density, sets the orientation and sizes
the screen in pixels. Every run, including recording, checks the Compose root against
the requested size. See `viewport.policy` for the mode. Review the changed images and
the inventory group when opting a case in. Its case ID stays the same.

Use the inventory command to verify the whole owner after editing. A focused pass covers
one case even if its discovery TSV lists the whole module.

```bash
make screenshot-verify-fast MODULE=:feature:savedfilters
```

The local shortcut reruns all screenshot tests in scope while reusing valid build inputs.
Use `make screenshot-verify` to force a full rebuild as CI does. These verification commands
leave reviewed goldens unchanged.

## Maintain and reuse

`make qa-validate` checks anchors, IDs, host bindings and state scope. `make qa-test` verifies
source refresh, searches, another-language configuration and project integration. Both run
in CI's existing always-run format/reporting checks; index-only changes do not force app lanes.

Copy the complete skill bundle into another project's skill location and adapt
`qa/project.config.json` using the [index contract](../skills/agent-qa/references/project-index.md).
Python 3.10+ standard library is sufficient; Make/Gradle/Kotlin are not prerequisites.
Existing project documentation can replace the index when the project has not adopted it.

This checkout exposes the tracked bundle through an ignored `.claude/skills/agent-qa` symlink,
also visible via `.agents/skills`. The reusable source is `skills/agent-qa`; local discovery
links and generated JSON are not committed.
