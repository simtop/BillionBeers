# Design-system governance

This document defines the supported surface and review contract for `:core:designsystem`. It is the
working agreement for this repository today; it is not a promise that the module is a published
binary library.

## Ownership

- `:shared:designsystem` owns portable semantic color/spacing/typography tokens and Material mapping.
  `:core:designsystem` supplies the Android theme facade, components and preview annotations.
- `:catalog` owns the interactive catalog shell. Catalog demos remain owned by the module that
  declares them. Vitrine discovers the demos and generates the providers.
- Changes to either surface should be reviewed as design-system changes, even when the code diff is
  small. CODEOWNERS names the current repository owner explicitly so that ownership remains visible
  if the catch-all rule changes.

## API categories

### Supported runtime API

These declarations are safe for application and feature modules to consume:

- `BillionBeersTheme` and its `brand`, `colorScheme`, `colors`, `spacing`, and `typography` accessors;
- semantic token value types and their composition locals when a consumer has a documented reason to
  provide a theme override;
- reusable components and helpers whose KDoc describes their behavior and accessibility contract.

A public declaration is not automatically supported API. Before adding one, decide whether a
consumer should be allowed to depend on it and document the decision in the declaration's KDoc.

### Implementation API

Primitive color values, Material color-scheme mapping, and private
layout helpers are implementation details. Keep them `internal` or `private`; consumers should use
semantic roles rather than raw palette values.

### Preview and catalog API

Preview annotations and catalog entry points are tooling APIs. They may be public because generated
KSP code or another module needs to load them, but they are not runtime design-system components.
Keep demo containers and preview-only providers out of the supported runtime API unless a consumer
actually needs them.

## Token governance

- Add semantic roles before adding a raw color or dimension.
- Reuse `BillionBeersTheme.colors`, `.spacing`, and `.typography` in reusable components. A raw value
  is acceptable only when it is intrinsic to a platform/material contract or is explained in review.
- Token changes must include the affected light/dark previews and a screenshot review. A rename or
  removal needs a migration note and a deprecation period when an in-repository consumer exists.
- Token value holders must remain immutable so Compose can reason about stability safely.
- Do not enable strict explicit-API or binary-compatibility tooling solely for this internal module.
  Revisit that decision when the design system gains an external consumer, a published artifact, or a
  separately versioned template.

## Component contract

### Brand control boundary

Product source sets use the `Brand*` controls in `:shared:designsystem`. Buttons, text, icons,
fields, app bars, navigation, cards, menus, badges, tabs and progress controls have one appearance
owner. Add a supported variant there when a screen needs a different control appearance. Do not
copy a Material control into a feature. Keep state, navigation, scrolling, responsive layout,
content images and interaction semantics with their existing owners.

Apply `BillionBeersTheme` at each host entry point, including startup, loading and failure views.
`SharedAppShell` also applies the theme to its navigation content.

`BillionBeersBrand` owns distinctive title/emphasis roles; `Color.kt` supplies every Material color
role explicitly and keeps availability, ABV/IBU and errors separate. General type and spacing remain
in `Type.kt` and `Spacing.kt`. `BrandAvailabilityBadge` and `BrandMetricCard` consume these pairs.
The iOS detail-title role retains its host-specific size within the same brand owner.

Android launcher widgets use the Glance adapter in `:core:designsystem`. The exported
`BillionBeersLightColors` and `BillionBeersDarkColors` support OS surfaces outside a Compose theme;
ordinary screens use the active `BillionBeersTheme` accessors. Native splash/placeholder colors
live under the core design-system resources. `BrandResourceTest` checks their compiled light/dark
values against the portable palette. Photographs, beer images and launcher artwork remain content
assets rather than palette tokens.

`BrandUiBoundaryTest` rejects direct Material controls/themes, BasicText controls, Glance text/images,
raw colors and local typography outside the two design-system modules. It checks imports (including
aliases and wildcards), qualified calls and typography overrides. Android XML color literals also
belong in the design system. Production `main`, `*Main`, `release` and `releaseSmoke` source sets
are covered, including new modules. Debug previews, tests, catalogs and the isolated multiplatform fixture are excluded.
Material layout/state APIs such as Scaffold and app-bar scroll behavior remain available. This is a
source architecture policy, not a proof of visual quality; review the screenshots and interactions.

### Metric colors

`BillionBeersTheme.colors.abvContainer` / `onAbvContainer` and `ibuContainer` /
`onIbuContainer` own the paired colors for metric chips and detail cards, with distinct light/dark
palettes. Apply the opaque on-color to values and small labels; reducing label opacity can put a
normal-text pair below 4.5:1. `ThemeTest` checks opacity and contrast for both pairs in both themes.
The catalog's Metric colors demo and light/dark previews show each pair together. Availability and
error colors are separate roles; the metric palette does not define their meaning.

### Beer rows on Android, Desktop and Web

[SharedBeerListItem](../shared/presentation/src/commonMain/kotlin/com/simtop/billionbeers/shared/presentation/SharedBeerListItem.kt)
owns the card layout, rounded image tile, text hierarchy and wrapping metrics. The row opens detail
as a single button and reports availability once as its state. It belongs in `:shared:presentation`
because it consumes a domain beer. iOS retains its own row.

Hosts supply localized labels, formatted numbers and artwork. The image slot receives a modifier
that fills the tile. The tile hides decorative artwork from accessibility services. When a
portable host needs a placeholder, `BeerImagePlaceholder` uses the mug in decorative row tiles
and translated text in detail. This avoids splitting words inside a 72dp tile at large text sizes.

- [Android](../presentation-utils/src/main/java/com/simtop/billionbeers/presentation/android/components/ComposeBeersListItem.kt)
  keeps Coil, shimmer, native translations and previews. Titles and taglines default to two lines
  with full text in semantics.
- Desktop uses Coil with crop, keeps full titles and taglines, and shows style and brewery when present.
- Web uses Fetch/Skia with a placeholder and `Fit` for the whole bottle. Titles wrap in full.

Run `make test MODULE=:shared:presentation` for sizing, RTL, light and dark themes, wrapping and row
semantics. Run `make desktop-test` for keyboard and mouse activation at compact and expanded widths
and French metadata at double text size. Android previews use `make screenshot-verify`.

### Navigation and favorite icons

[SharedAppHost](../shared/app/src/commonMain/kotlin/com/simtop/billionbeers/shared/app/SharedAppShell.kt)
supplies Desktop, iOS and Web with the same core Material Home, Favorite and auto-mirrored List
icons as Android. Favorite uses an outline when unselected and a filled heart when selected.
The control owns the selected state. Its icon receives the localized action description.
`SharedAppIconTest` checks the fill change, mirrored list and localized descriptions at double
text size.

[SharedBackIcon](../shared/presentation/src/commonMain/kotlin/com/simtop/billionbeers/shared/presentation/SharedBackIcon.kt)
provides the portable 24dp Back vector. Android uses its auto-mirrored Material arrow.
`BackIconRenderTest` verifies direction, size, description and visible pixels at normal and double
text size. `make web-verify` exercises Back, browser history and the accessible favorite action.

### Empty results and recovery

[SharedErrorView](../shared/presentation/src/commonMain/kotlin/com/simtop/billionbeers/shared/presentation/SharedErrorView.kt)
centers a message and a Retry button in the available pane. It reserves icon spacing only when
the caller supplies an icon. The message has a polite live region and the whole panel scrolls
when the content exceeds the pane height.

Desktop, iOS and Web use the shared shell's default renderer. It resolves the error key through
Compose Resources so an empty catalog, lost connection, denied request and rate limit have
distinct messages. Web startup supplies its own translated message and retry callback. Android
keeps its native resource adapter and supplies a warning icon for failures. An empty catalog
keeps Retry without the warning. Paging failures keep existing results and use the inline footer.

`DesktopRecoveryTest` exercises localized messages, live regions and Retry in a short pane at
double text size. `DetailLoadRecoveryTest` checks that Retry reloads the beer and Back restores the list.

### Reusable component states

[SharedFilterPresetForm](../shared/presentation/src/commonMain/kotlin/com/simtop/billionbeers/shared/presentation/SharedFilterPresetForm.kt)
owns the saved-filter editor/action layout on Android and in the shared shell. A full-width,
single-line name field sits above Save so large text and translated actions cannot consume its
width. Hosts provide labels, the draft, query eligibility and save callbacks. The form enforces the
64-character limit and blank-name disablement; hosts clear the draft after success and retain it
after failure. Android's `ComposeFilterPresetForm` remains its resource adapter.

The shared shell reserves feedback space above navigation, or at the bottom when navigation is
absent. Feedback may reduce the visible list area temporarily; it must not cover the retry action.
The shared renderer's `FilterPresetFormLayoutTest` covers Catalog, Search and Browse at compact
width, 2× text, long French fixture labels and RTL, plus query/draft preservation and non-overlap.
The Web production smoke checks all three forms at 320px and exercises saving/persistence/history.
Injected French labels do not establish localization of the English Web shell or spoken accessibility.

A component is governed when it is intended for reuse outside its defining source file. Its API and
previews should make the following states explicit where the component supports them:

- loading/progress;
- error or retry;
- disabled;
- selected/unselected;
- long or translated text.

Not every component supports every state. The preview or KDoc should say which states do not apply
rather than inventing fake variants. Screen-level state previews are valuable but do not replace a
contract for a reusable design-system component.

Interactive components must:

- expose a meaningful label, role, and state through Compose semantics;
- keep the complete target at least 48dp when the design system owns the interaction;
- preserve keyboard and screen-reader activation; and
- avoid hiding an interaction behind an unlabeled generic click helper.

Screenshots prove layout and visual states. Semantics tests prove behavior. Use both when a governed
component owns interaction; do not treat a passing screenshot as accessibility evidence.

## Preview and visual review

- Use the shared preview annotations in `DesignAnnotations.kt` rather than one-off copies.
- Apply `AccessibilityMatrixPreview` to a small representative set: it expands to light/dark,
  1.0/1.5/2.0 font scale, English/long-text locale/RTL, and compact/expanded widths.
- Keep ordinary state previews focused. Add loading, error, disabled, selected, and long-text cases
  only where the component supports them.
- `make screenshot-record MODULE=:core:designsystem` updates goldens through the normal review PR.
  `make screenshot-verify MODULE=:core:designsystem` must pass before merging visual changes.
- The Paparazzi HTML report at
  `core/designsystem/build/reports/paparazzi/debug/index.html` is the local/CI visual review
  surface. CI already archives `**/build/reports/paparazzi/`; a custom gallery site is not required
  for this module.

## Deprecation and review checklist

For a design-system change, reviewers should be able to answer yes to these questions:

1. Is the declaration intentionally supported runtime API, implementation API, or tooling API?
2. Does the change use semantic tokens and preserve light/dark behavior?
3. Are the applicable component states represented by previews?
4. Do interactive semantics, labels, roles, and minimum target sizes remain correct?
5. Were screenshot goldens verified and the Paparazzi report inspected when visuals changed?
6. If an API is removed or renamed, is there a migration path and a deprecation period for current
   consumers?

When the module becomes independently published or consumed by another repository, add an API dump
or binary-compatibility check in the same change that establishes that external boundary.
