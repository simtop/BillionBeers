package com.simtop.feature.beerslist

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.test.junit4.createComposeRule
import com.simtop.billionbeers.core.designsystem.theme.BillionBeersTheme
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.presentation.android.R as PresentationUtilsR
import com.simtop.billionbeers.testing.android.withFailureScreenshot
import com.simtop.billionbeers.testing.domain.fakeBeerModel
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.PagedListFooter
import com.simtop.core.core.PagedListUiModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The half of load-more that a JVM test cannot reach: a real `LazyColumn` laying itself out and
 * feeding [com.simtop.billionbeers.shared.presentation.InfiniteListHandler] through `snapshotFlow`.
 *
 * The signal logic itself is covered by `InfiniteListHandlerTest` in `:shared:presentation`. This
 * test verifies the real layout wiring - whether the handler observes the same `LazyListState` the
 * `LazyColumn` uses - and whether the screen's own suppression rule holds.
 */
class BeersListPagingUiTest {

  private val composeTestRule = createComposeRule()
  @get:Rule val failureScreenshots = withFailureScreenshot(composeTestRule)

  /**
   * Long enough that the bottom is well off-screen on first layout - the tests assert the callback
   * has *not* fired before scrolling, which is what proves they are testing the scroll rather than
   * a list that was already at its end.
   */
  private val beers: List<Beer> =
    List(40) { index -> fakeBeerModel.copy(id = "$index", name = "Beer $index") }

  private val lastBeerIndex = beers.lastIndex

  private fun setContent(footer: PagedListFooter, onScrollToBottom: () -> Unit) {
    composeTestRule.setContent { Content(footer = footer, onScrollToBottom = onScrollToBottom) }
  }

  @Composable
  private fun Content(footer: PagedListFooter, onScrollToBottom: () -> Unit) {
    BillionBeersTheme {
      BeersListContent(
        viewState =
          CommonUiState.Success(
            PagedListUiModel(items = beers, footer = footer, totalCount = beers.size)
          ),
        onBeerClick = {},
        onSearchClick = {},
        onBrowseClick = {},
        onSaveQuery = { false },
        onScrollToBottom = onScrollToBottom,
        onRefresh = {},
        onRetry = {},
        onRetryLoadMore = {},
      )
    }
  }

  @Test
  fun scrollingToTheBottomRequestsTheNextPage() {
    var loadMoreCount = 0
    setContent(PagedListFooter.Hidden) { loadMoreCount++ }

    beersList(composeTestRule) {
      waitForIdle()
      assertEquals(
        "load-more fired before any scroll - the list was already at its end",
        0,
        loadMoreCount,
      )
      // The list's own controls, checked while the screen is up rather than in a test of their own.
      assertInteractiveNodesAreAccessible()

      scrollToBeerAt(lastBeerIndex)

      // The callback runs from a LaunchedEffect collecting a snapshotFlow, so it can land after the
      // scroll returns. Waiting on the condition rather than asserting straight away is what keeps
      // this from passing on a warm local device and flaking on a CI runner.
      waitUntil(WAIT_TIMEOUT_MS) { loadMoreCount > 0 }
    }

    assertEquals(1, loadMoreCount)
  }

  /**
   * The rule at `BeersListScreen`'s `footer !is PagedListFooter.Retry` guard: after a failed load
   * the user is parked at the bottom, so auto-load has to stand down and let the Retry button be
   * the only way forward. Otherwise scrolling away and back silently re-fires the request the user
   * was just told had failed.
   *
   * Structured so it cannot pass vacuously: it asserts the retry footer is on screen after the
   * scroll, which proves the gesture actually reached the bottom. A negative assertion alone would
   * also "pass" if the scroll had done nothing at all.
   */
  @Test
  fun theRetryFooterSuspendsAutoLoad() {
    var loadMoreCount = 0
    setContent(PagedListFooter.Retry) { loadMoreCount++ }

    beersList(composeTestRule) {
      waitForIdle()
      assertEquals(0, loadMoreCount)

      // One past the last beer: the retry footer is its own item in the lazy list.
      scrollToBeerAt(lastBeerIndex + 1)
      waitForIdle()

      assertLoadMoreFailedFooterIsDisplayed()
      assertInteractiveNodesAreAccessible()
    }

    assertEquals(
      "auto-load fired while the retry footer was up - the user must drive this with Retry",
      0,
      loadMoreCount,
    )
  }

  private fun showCatalogState(
    state: CommonUiState<PagedListUiModel<Beer>>,
    onRetry: () -> Unit = {},
  ) {
    composeTestRule.setContent {
      BillionBeersTheme {
        BeersListContent(
          viewState = state,
          onBeerClick = {},
          onSearchClick = {},
          onBrowseClick = {},
          onSaveQuery = { false },
          onScrollToBottom = {},
          onRefresh = {},
          onRetry = onRetry,
          onRetryLoadMore = {},
        )
      }
    }
  }

  @Test
  fun emptyCatalogAnnouncesAnEmptyResultAndOffersRetry() {
    var attempts = 0
    showCatalogState(CommonUiState.Empty) { attempts++ }
    beersList(composeTestRule) {
      val message = string(PresentationUtilsR.string.browse_no_beers)
      assertTextIsDisplayed(message)
      assertTextHasLiveRegion(message, LiveRegionMode.Polite)
      clickOnNodeWithText(string(PresentationUtilsR.string.retry))
      waitForIdle()
    }
    assertEquals(1, attempts)
  }

  @Test
  fun screenErrorsAreAnnouncedPolitely() {
    val message = "The catalog could not be refreshed."
    showCatalogState(CommonUiState.Error(message = message))
    beersList(composeTestRule) {
      assertTextIsDisplayed(message)
      assertTextHasLiveRegion(message, LiveRegionMode.Polite)
      assertInteractiveNodesAreAccessible()
    }
  }

  private companion object {
    const val WAIT_TIMEOUT_MS = 5_000L
  }
}
