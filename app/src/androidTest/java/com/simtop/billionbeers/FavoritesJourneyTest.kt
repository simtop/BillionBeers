package com.simtop.billionbeers

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.simtop.billionbeers.di.FakeBeersRepositoryModule
import com.simtop.billionbeers.fakes.FakeSplitInstallManager
import com.simtop.billionbeers.presentation.android.R as PresentationR
import com.simtop.billionbeers.testing.android.withFailureScreenshot
import com.simtop.billionbeers.testing.domain.fakeBeerModel
import com.simtop.billionbeers.utils.detailScreen
import com.simtop.billionbeers.utils.homeScreen
import com.simtop.billionbeers.utils.runMainActivityTest
import dev.zacsweers.metro.createGraphFactory
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class FavoritesJourneyTest {

  private val composeTestRule = createEmptyComposeRule()
  @get:Rule val failureScreenshots = withFailureScreenshot(composeTestRule)

  private val beer =
    fakeBeerModel.copy(
      id = "favorites-journey",
      name = "Favorites journey",
      description = "A beer opened from the Favorites screen.",
    )

  @Before
  fun setUp() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    val repository = FakeBeersRepositoryModule.fakeBeersRepository
    repository.setBeersObservationFlow(null)
    repository.setFavoriteBeersObservationFlow(null)
    repository.setExceptionToThrow(null)
    repository.setBeers(listOf(beer))

    val graph = createGraphFactory<TestAppGraph.Factory>().create(context = context)
    (graph.splitInstallManager as FakeSplitInstallManager).reset()
    (context as BillionBeersApplication).activateAppGraph(graph)
  }

  @Test
  fun favoriteCanBeOpenedFromFavoritesAndRemovedBackToEmptyState() =
    runMainActivityTest(composeTestRule) {
      val context = InstrumentationRegistry.getInstrumentation().targetContext
      val add = context.getString(PresentationR.string.add_to_favorites)
      val remove = context.getString(PresentationR.string.remove_from_favorites)
      val beerRow = hasTestTag("beer_list_item") and hasText(beer.name)

      homeScreen {
        waitUntilNodeWithTextIsDisplayed(beer.name)
        clickOnBeer(beer.name)
      }
      detailScreen { waitUntilNodeWithTextIsDisplayed(beer.description) }
      onNodeWithContentDescription(add).assertIsNotSelected().performClick()
      onNodeWithContentDescription(remove).assertIsDisplayed().assertIsSelected()
      pressBack()

      onNodeWithTag("favorites_tab").performClick()
      onNodeWithTag("favorites_tab").assertIsSelected()
      onNode(beerRow).assertIsDisplayed().performClick()
      detailScreen { waitUntilNodeWithTextIsDisplayed(beer.description) }
      onNodeWithContentDescription(remove).performClick()
      onNodeWithContentDescription(add).assertIsDisplayed().assertIsNotSelected()
      pressBack()

      onNodeWithTag("favorites_tab").assertIsSelected()
      onNodeWithTag("favorites_empty").assertIsDisplayed()
      onNode(beerRow).assertDoesNotExist()
    }
}
