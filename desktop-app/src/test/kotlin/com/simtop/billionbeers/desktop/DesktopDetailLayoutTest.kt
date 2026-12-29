package com.simtop.billionbeers.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.shared.app.detailStrings
import com.simtop.billionbeers.shared.beerdetail.SharedBeerDetailContent
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
class DesktopDetailLayoutTest {
  private val original = Locale.getDefault()

  @After
  fun restoreLocale() {
    Locale.setDefault(original)
  }

  @Test
  fun factsScrollAboveAvailabilityInBothPaneSizes() {
    checkLayout(Size(390f, 844f), 1f, LayoutDirection.Ltr)
    checkLayout(Size(1100f, 800f), 1f, LayoutDirection.Ltr)
  }

  @Test
  fun largeTextAndRightToLeftKeepTheActionReachable() {
    checkLayout(Size(320f, 400f), 2f, LayoutDirection.Rtl)
  }

  private fun checkLayout(size: Size, scale: Float, direction: LayoutDirection) {
    Locale.setDefault(Locale.FRENCH)
    runSkikoComposeUiTest(size = size, density = Density(1f, scale)) {
      var available by mutableStateOf(true)
      val beer =
        Beer.empty.copy(
          name = "Pale ale",
          breweryName = "Brasserie du Lac",
          description = if (size.width > 800f) "" else "Houblon ".repeat(200),
          releasedYear = 1980,
        )
      setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
          BillionBeersTheme(darkTheme = false) {
            SharedBeerDetailContent(
              beer = beer.copy(availability = available),
              strings = detailStrings(desktopHost.formatMetric),
              onBackClick = {},
              onToggleAvailability = { available = !available },
              onToggleFavorite = {},
              backIcon = desktopHost.backIcon,
              favoriteIcon = desktopHost.favoriteIcon,
              imageContent = desktopHost.imageContent,
              contentModifier = Modifier.testTag("body"),
              availabilityModifier = Modifier.testTag("availability"),
              animationsDisabled = true,
            )
          }
        }
      }
      val action = onNodeWithTag("availability")
      val body = onNodeWithTag("body")
      fun assertSeparate() {
        val viewport = body.fetchSemanticsNode().boundsInRoot
        val button = action.fetchSemanticsNode().boundsInRoot
        assertTrue(
          "Expected a visible body above the action: $viewport, $button",
          viewport.height > 0 && viewport.bottom <= button.top,
        )
        action.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
      }
      assertSeparate()
      onNodeWithText(beer.breweryName).assertIsDisplayed()
      if (beer.description.isEmpty()) onNodeWithText("Description").assertDoesNotExist()
      onNodeWithText("1980").performScrollTo().assertIsDisplayed()
      for ((label, state) in
        listOf("Marquer comme vide" to "Disponible", "Remplir les fûts" to "Rupture de stock")) {
        assertSeparate()
        onNodeWithText(label)
          .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
          .performClick()
      }
    }
  }
}
