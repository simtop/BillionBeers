package com.simtop.billionbeers.robots

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import com.simtop.billionbeers.presentation.android.R
import com.simtop.billionbeers.testing.android.BaseTestRobot
import com.simtop.feature.beerslist.R as BeersListR

fun homeScreen(composeTestRule: ComposeTestRule, func: HomeScreenRobot.() -> Unit) =
  HomeScreenRobot(composeTestRule).apply { func() }

class HomeScreenRobot(private val rule: ComposeTestRule) :
  BaseTestRobot(rule, supportsActivityRecreation = true) {

  fun clickOnBrowse() {
    clickOnNodeWithContentDescription(string(BeersListR.string.beers_browse))
  }

  fun clickOnSearch() {
    clickOnNodeWithContentDescription(string(BeersListR.string.beers_search))
  }

  fun assertCloseSearchIsDisplayed() {
    assertNodeWithContentDescriptionIsDisplayed(string(BeersListR.string.beers_close_search))
  }

  fun assertBeerNameIsDisplayed(beerName: String) {
    assertTextIsDisplayed(beerName)
  }

  fun assertBeerListIsDisplayed() {
    assertNodeWithTagIsDisplayed("beer_list")
  }

  fun clickOnBeer(beerName: String) {
    clickOnNodeWithText(beerName)
  }

  private fun assertAvailability(beerName: String, status: String) {
    rule
      .onNodeWithText(beerName)
      .assertIsDisplayed()
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
  }

  fun assertBeerIsAvailable(beerName: String) {
    assertAvailability(beerName, string(R.string.beer_available))
  }

  fun assertBeerIsUnavailable(beerName: String) {
    assertAvailability(beerName, string(R.string.beer_out_of_stock))
  }
}
