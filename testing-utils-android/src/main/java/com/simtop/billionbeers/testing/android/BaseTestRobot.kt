package com.simtop.billionbeers.testing.android

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/**
 * Shared Compose test actions. Set [supportsActivityRecreation] only when the host Activity
 * reinstalls its screen content from `onCreate` during Activity recreation.
 */
open class BaseTestRobot(
  private val composeTestRule: ComposeTestRule,
  private val supportsActivityRecreation: Boolean = false,
) {

  // Even a successful single-node lookup formats merged semantics on the calling thread.
  // Wait once before entering main. Nested implicit waits would try to idle the UI from itself.
  @OptIn(ExperimentalTestApi::class)
  private fun withIdleSemantics(action: () -> Unit) {
    composeTestRule.runOnIdle { composeTestRule.runWithoutImplicitWait(action) }
  }

  /**
   * Check each displayed action for missing or redundant labels. For example, an
   * `Icon(contentDescription = null)` inside an `IconButton` renders identically and passes
   * screenshot verification.
   *
   * Read against the *merged* semantics tree on purpose. A clickable `Row` holding a `Text` owns no
   * label of its own but merges the text of its children into one control. Checking the unmerged
   * tree would flag every such row as a false positive.
   *
   * Why this and not the Accessibility Test Framework, which is the usual recipe (Espresso's
   * `AccessibilityChecks.enable()`, or ATF behind Compose's `composeAccessibilityValidator`):
   * **measured, ATF is blind to Compose here.** It builds its hierarchy by walking `View` children,
   * and a Compose screen is one `AndroidComposeView` whose content lives in virtual
   * `AccessibilityNodeInfo` nodes it never descends into. Wired up against espresso-accessibility
   * 3.7.0 (ATF 3.1.2) it returned exactly one finding on every screen - `SpeakableTextPresentCheck`
   * against `AndroidComposeView` itself, id -1 - and a deliberately unlabelled back button added to
   * the search screen did **not** change that result. One guaranteed false positive, zero true
   * positives. Revisit only with an ATF that accepts an `AccessibilityNodeInfo` root.
   */
  fun assertEveryClickableIsLabelled() = withIdleSemantics {
    val candidates =
      composeTestRule.onAllNodes(
        SemanticsMatcher("clickable node with missing or redundant accessibility labels") { node ->
          node.config.contains(SemanticsActions.OnClick) && node.config.labelIssue() != null
        }
      )

    // Displayed only. The semantics tree also holds what is composed but off-screen - a closed
    // drawer, a lazy list's prefetched rows - and a screen reader cannot reach those either, so
    // flagging them would report defects no user can hit. Filtered here rather than in the matcher
    // because isDisplayed() is defined on the interaction, not on the node.
    val violations =
      (0 until candidates.fetchSemanticsNodes().size)
        .map { candidates[it] }
        .filter {
          it.isDisplayed()
        }

    if (violations.isNotEmpty()) {
      val detail =
        violations.joinToString("\n") { interaction ->
          val node = interaction.fetchSemanticsNode()
          "  - node ${node.id}, testTag=" +
            "${node.config.getOrNull(SemanticsProperties.TestTag) ?: "(none)"}, " +
            "role=${node.config.getOrNull(SemanticsProperties.Role)}, " +
            "bounds=${node.boundsInRoot}, ${node.config.labelIssue()}"
        }
      throw AssertionError(
        "${violations.size} clickable node(s) have missing or redundant accessibility labels:\n$detail"
      )
    }
  }

  // Compare exact labels within one control. Repeated words, sibling rows and user-entered
  // text are not evidence of duplicate announcements.
  private fun SemanticsConfiguration.labelIssue(): String? {
    if (contains(SemanticsProperties.EditableText)) return null
    val descriptions =
      getOrNull(SemanticsProperties.ContentDescription)
        .orEmpty()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val text =
      getOrNull(SemanticsProperties.Text)
        .orEmpty()
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
    val state = getOrNull(SemanticsProperties.StateDescription)?.trim()
    return when {
      descriptions.isEmpty() && text.isEmpty() -> "missing label"
      descriptions.distinct().size != descriptions.size -> "repeated content description"
      descriptions.any { it in text } -> "content description repeats text"
      state != null && (state in descriptions || state in text) -> "state repeats label"
      else -> null
    }
  }

  /** Fails when a displayed clickable target is smaller than the design-system minimum. */
  fun assertEveryClickableMeetsMinimumTouchTarget() = withIdleSemantics {
    val candidates =
      composeTestRule.onAllNodes(
        SemanticsMatcher("clickable node smaller than the minimum touch target") { node ->
          node.config.contains(SemanticsActions.OnClick)
        }
      )
    val minimumSizePx = MIN_INTERACTIVE_TARGET_DP * composeTestRule.density.density
    val undersized =
      (0 until candidates.fetchSemanticsNodes().size)
        .map { candidates[it] }
        .filter { it.isDisplayed() }
        .mapNotNull { interaction ->
          val node = interaction.fetchSemanticsNode()
          val bounds = node.touchBoundsInRoot
          if (bounds.width < minimumSizePx || bounds.height < minimumSizePx) {
            Triple(node.id, node.config.getOrNull(SemanticsProperties.TestTag), bounds)
          } else {
            null
          }
        }

    if (undersized.isNotEmpty()) {
      val detail =
        undersized.joinToString("\n") { (id, testTag, bounds) ->
          val widthDp = bounds.width / composeTestRule.density.density
          val heightDp = bounds.height / composeTestRule.density.density
          "  - node $id, testTag=${testTag ?: "(none)"}, " +
            "touch target=${widthDp}dp × ${heightDp}dp"
        }
      throw AssertionError(
        "${undersized.size} displayed clickable node(s) are below " +
          "${MIN_INTERACTIVE_TARGET_DP}dp in width or height:\n$detail"
      )
    }
  }

  /** Checks labels and minimum target size for every displayed clickable node. */
  fun assertInteractiveNodesAreAccessible() {
    assertEveryClickableIsLabelled()
    assertEveryClickableMeetsMinimumTouchTarget()
  }

  fun clickOnNodeWithTag(testTag: String) {
    withIdleSemantics { composeTestRule.onNodeWithTag(testTag).performClick() }
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  fun clickOnNodeWithText(text: String) {
    withIdleSemantics { composeTestRule.onNodeWithText(text).performClick() }
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  fun clickOnNodeWithContentDescription(label: String) {
    withIdleSemantics { composeTestRule.onNodeWithContentDescription(label).performClick() }
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  fun assertTextIsDisplayed(text: String) {
    composeTestRule.onNodeWithText(text).assertIsDisplayed()
  }

  fun assertTextIsSelected(text: String) {
    composeTestRule.onNodeWithText(text).assertIsSelected()
  }

  fun assertNodeWithTagIsDisplayed(testTag: String) {
    composeTestRule.onNodeWithTag(testTag).assertIsDisplayed()
  }

  fun assertNodeWithTextsIsDisplayed(vararg texts: String) {
    composeTestRule.onNode(texts.map(::hasText).reduce(SemanticsMatcher::and)).assertIsDisplayed()
  }

  /**
   * Types through the real input connection, one commit per call - not a state assignment. That is
   * the point of doing it on a device: it exercises the IME path a user actually goes through.
   */
  fun typeIntoNodeWithTag(testTag: String, text: String) {
    composeTestRule.onNodeWithTag(testTag).performTextInput(text)
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  fun assertNodeWithTagIsFocused(testTag: String) {
    composeTestRule.onNodeWithTag(testTag).assertIsFocused()
  }

  fun assertNodeWithTagHasRole(testTag: String, role: Role) {
    composeTestRule
      .onNodeWithTag(testTag)
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, role))
  }

  fun assertNodeWithTagHasStateDescription(testTag: String, description: String) {
    composeTestRule
      .onNodeWithTag(testTag)
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, description))
  }

  fun assertTextHasLiveRegion(text: String, mode: LiveRegionMode) {
    composeTestRule
      .onNodeWithText(text)
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, mode))
  }

  /**
   * Scrolls a lazy list by index rather than by pixel offset, so a test states the item it wants
   * rather than a distance that depends on the device's density and item heights.
   */
  fun scrollToIndexInNodeWithTag(testTag: String, index: Int) {
    composeTestRule.onNodeWithTag(testTag).performScrollToIndex(index)
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  fun waitForIdle() {
    composeTestRule.waitForIdle()
  }

  fun waitUntil(timeoutMillis: Long = 5000, condition: () -> Boolean) {
    composeTestRule.waitUntil(timeoutMillis, condition)
  }

  fun assertNodeWithContentDescriptionIsDisplayed(label: String) {
    composeTestRule.onNodeWithContentDescription(label).assertIsDisplayed()
  }

  fun assertNodeWithContentDescriptionDoesNotExist(label: String) {
    composeTestRule.onNodeWithContentDescription(label).assertDoesNotExist()
  }

  fun string(@StringRes resId: Int): String =
    InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

  @OptIn(ExperimentalTestApi::class)
  fun waitUntilNodeWithTextIsDisplayed(text: String, timeoutMillis: Long = 5000) {
    composeTestRule.waitUntilExactlyOneExists(hasText(text), timeoutMillis)
  }

  fun pressBack() {
    Espresso.pressBack()
    composeTestRule.waitForIdle()
    recreateActivityIfRequested()
    assertInteractiveNodesAreAccessible()
  }

  /**
   * The monthly forward-compat lane sets this runner argument to make each robot action on a
   * recreation-capable app host an Activity recreation test. Component-test content is hosted by a
   * generic test Activity and cannot be reconstructed after recreation, so those robots are
   * excluded.
   */
  private fun recreateActivityIfRequested() {
    if (!supportsActivityRecreation) return

    val instrumentation = InstrumentationRegistry.getInstrumentation()
    if (
      !InstrumentationRegistry.getArguments()
        .getString(UI_TEST_CHECK_SCREEN_ROTATION_ARGUMENT)
        .toBoolean()
    ) {
      return
    }

    composeTestRule.waitForIdle()
    instrumentation.waitForIdleSync()
    val activityMonitor = ActivityLifecycleMonitorRegistry.getInstance()
    var activity: android.app.Activity? = null
    instrumentation.runOnMainSync {
      activity = activityMonitor.getActivitiesInStage(Stage.RESUMED).firstOrNull()
    }
    val activityToRecreate =
      activity ?: error("UI_TEST_CHECK_SCREEN_ROTATION requires a resumed Activity")

    instrumentation.runOnMainSync { activityToRecreate.recreate() }
    var replacementResumed = false
    composeTestRule.waitUntil(timeoutMillis = ACTIVITY_RECREATION_TIMEOUT_MILLIS) {
      instrumentation.runOnMainSync {
        replacementResumed =
          activityMonitor.getActivitiesInStage(Stage.RESUMED).any { it !== activityToRecreate }
      }
      replacementResumed
    }
    composeTestRule.waitForIdle()
  }

  private companion object {
    const val MIN_INTERACTIVE_TARGET_DP = 48f
    const val UI_TEST_CHECK_SCREEN_ROTATION_ARGUMENT = "UI_TEST_CHECK_SCREEN_ROTATION"
    const val ACTIVITY_RECREATION_TIMEOUT_MILLIS = 10_000L
  }
}
