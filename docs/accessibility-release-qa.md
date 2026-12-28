# Accessibility release QA

## Automated checks first

Use `BrandCard(onClick = …)` for a card that opens a destination. The design system supplies the
button role. A static card can contain independent controls without becoming a button itself.
Let the row name the beer and report availability once. Its artwork and visible badge are decorative
to a screen reader. A favorite action uses a localized label and a separate selected flag.

- `make test` exercises the shared row at normal and double text size, including RTL, and checks
  interactive and static cards, keyboard and mouse activation, and favorite state on Desktop.
- `make ui-test-managed MODULE=:app` runs the screen journeys. After robot actions,
  `assertInteractiveNodesAreAccessible()` checks displayed clickable controls in the merged
  Compose tree. It reports missing labels, repeated descriptions, text repeated as a description,
  state repeated as a label and small targets. Call it explicitly after a screen settles if the
  test navigates without a robot. It only inspects the states the test reaches.
- `make release-smoke` checks the named beer's Android accessibility state through an edit,
  Back and relaunch in the minified build. A separate unmerged-tree test checks the visible badge.
- `make web-verify` reads the browser accessibility tree before and after toggling Favorite.
  It expects one button with the current action as its name and rejects a repeated description.
  It also forces a storage failure in French, Spanish and English, clicks the translated retry
  button and checks that the original detail link still opens.

When a regression surfaces, reproduce it at the smallest level that can observe it. Exact label
comparisons cannot predict speech or detect every paraphrase. Keyboard focus can also differ from
screen-reader focus. For release candidates, use TalkBack and a hardware keyboard on real devices
to verify those behaviors and the remaining matrix below.

## Matrix

Run the checklist for:

- English (`en`) and French (`fr`) resource builds;
- Arabic (`ar`) with right-to-left layout;
- compact phone width;
- expanded tablet or unfolded-foldable width;
- normal, 1.5x, and 2.0x system font scales;
- light and dark themes.

Use representative catalog, search, browse, and detail states, including loading, error, retry,
long-content, and end-of-list states.

## TalkBack

- [ ] Focus starts on a sensible, visible control and follows reading order from app bar to content.
- [ ] Back, search, browse, clear, tabs, beer rows, retry, and availability controls announce a useful label.
- [ ] Interactive controls announce the correct role: button, tab, or text field.
- [ ] The availability control announces its current state, and the announcement changes after toggling.
- [ ] Selecting the Browse tabs announces the selected tab and does not leave focus stranded.
- [ ] Error messages and retry affordances are announced after an error appears.
- [ ] Pull-to-refresh, load-more failure, and end-of-list feedback are understandable without sight.
- [ ] Long names, descriptions, and translated strings are not truncated in a way that hides meaning.
- [ ] RTL reading order, back navigation, icons, and scrolling feel natural in Arabic.
- [ ] The rotor or controls navigation reaches every actionable element and skips decorative images.
- [ ] Focus remains usable when content changes, when a dialog appears, and after returning from detail.

## Keyboard and IME

- [ ] Tab and Shift-Tab traverse controls in a logical order on an expanded device.
- [ ] Enter or Space activates focused buttons, tabs, rows, retry, and availability actions.
- [ ] The search field receives focus, exposes its label/hint, and accepts text from a physical keyboard.
- [ ] The clear action becomes reachable when text is present and returns focus to a sensible location.
- [ ] The IME action and Back dismiss or navigate as expected without losing the query.
- [ ] The keyboard does not cover the active field, error action, or availability control.
- [ ] Focus and traversal remain logical at 1.5x and 2.0x font scales and in RTL.

## Reduced motion and form factors

- [ ] With system animator duration set to zero, state changes remain understandable and no control is
  stranded by an animation.
- [ ] On a compact phone, content scrolls without horizontal clipping or unreachable controls.
- [ ] On a tablet and an unfolded foldable, expanded content uses the available width without making
  text or actions uncomfortably distant.
- [ ] Rotation or fold/unfold preserves the current destination and does not lose the active query,
  selected tab, or visible state unexpectedly.

Record device, Android version, locale, font scale, theme, and any failed step with the release QA
result. Adaptive multi-pane navigation is a separate implementation follow-up; this checklist is
intended to expose its product-level failures before that work lands.

## Debug-build keyboard regression

The Android debug wrapper must not introduce hidden focus targets into these journeys. A closed
Material drawer keeps its content composed off-screen; keyboard focus can still enter those
controls even when a layout dump omits them. BillionBeers composes debug controls only while the
drawer is open or opening, and enables drawer swipes after long-pressing the Catalog title reveals
its trigger. The state-aware drawer sheet handles Back without leaving the current screen.

The production-host regressions in
[MainActivityComposeTest](../app/src/androidTest/java/com/simtop/billionbeers/MainActivityComposeTest.kt)
check that Tab reaches a populated Search result without focusing off-screen controls, Enter opens
detail, and Back restores focus so Space can reopen the same row without another Tab. The test
checks focus again on the second return. A second case checks that an
unrevealed drawer does not open on swipe, while the revealed trigger opens its controls and Back
closes them. Run the bounded cases on a selected disposable device:

```bash
ANDROID_SERIAL=<serial> make ui-test MODULE=:app \
  UI_TEST_CLASS='com.simtop.billionbeers.MainActivityComposeTest#keyboardCanReachAndActivateASearchResult,com.simtop.billionbeers.MainActivityComposeTest#debugDrawerRequiresRevealAndBackReturnsToContent'
```

These are injected key/touch events with repository fakes. They complement live QA and do not
prove physical-keyboard behavior, TalkBack speech, or accessibility parity across hosts.
