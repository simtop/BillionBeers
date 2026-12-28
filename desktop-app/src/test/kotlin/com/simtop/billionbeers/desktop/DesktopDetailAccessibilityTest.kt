package com.simtop.billionbeers.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.shared.app.detailStrings
import com.simtop.billionbeers.shared.beerdetail.SharedBeerDetailContent
import com.simtop.billionbeers.shared.designsystem.controls.BrandCard
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalTestApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
class DesktopDetailAccessibilityTest {
  private val originalLocale = Locale.getDefault()

  @Before
  fun useEnglishLabels() {
    Locale.setDefault(Locale.ENGLISH)
  }

  @After
  fun restoreLocale() {
    Locale.setDefault(originalLocale)
  }

  @Test
  fun controlsRemainVisibleOverWhiteImagesAndTwoLineTitleHasRoom() =
    runSkikoComposeUiTest(size = Size(390f, 844f)) {
      val name = "Gypsy gyp Porter\nwith descending letters"
      setContent {
        SharedBeerDetailContent(
          beer = Beer.empty.copy(name = name),
          strings = detailStrings(desktopHost.formatMetric),
          onBackClick = {},
          onToggleAvailability = {},
          onToggleFavorite = {},
          backIcon = desktopHost.backIcon,
          favoriteIcon = desktopHost.favoriteIcon,
          imageContent = { _, _, modifier -> Box(modifier.background(Color.White)) },
        )
      }
      for (label in listOf("Back", "Add to favorites")) {
        val button = onNodeWithContentDescription(label)
        button.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val pixels = button.captureToImage().toPixelMap()
        val darkPixels =
          (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x -> pixels[x, y].red < 0.5f }
          }
        assertTrue("$label needs a contrasting backdrop", darkPixels > 500)
        val lightPixels =
          (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x ->
              val pixel = pixels[x, y]
              pixel.red > 0.8f && pixel.green > 0.8f && pixel.blue > 0.8f
            }
          }
        assertTrue("$label needs a visible light icon on the dark hero", lightPixels > 25)
      }
      val title = onNodeWithText(name).fetchSemanticsNode().boundsInRoot
      assertTrue("Title must have bottom space before the header ends", title.bottom < 350f)
      assertTrue("Two lines must fit", title.height > 60f)
      val file = File("build/qa/detail-white-image.png")
      file.parentFile.mkdirs()
      ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

  @Test
  fun brandCardOnlyExposesAButtonWhenInteractive() = runSkikoComposeUiTest {
    setContent {
      Column {
        BrandCard(onClick = {}) { BrandText("Open catalog") }
        BrandCard(modifier = Modifier.testTag("summary")) { BrandText("Catalog summary") }
      }
    }
    onNodeWithText("Open catalog")
      .assertHasClickAction()
      .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    onNodeWithTag("summary")
      .assertHasNoClickAction()
      .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
  }

  @Test
  fun keyboardCanOpenCatalogRowAtBothWidths() {
    for (size in listOf(Size(390f, 844f), Size(1100f, 800f))) {
      runSkikoComposeUiTest(size = size) {
        var opens = 0
        val beer = Beer.empty.copy(name = "Keyboard Porter", imageUrl = "file:///missing.png")
        setContent { desktopHost.beerRow(beer) { opens++ } }
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithText(beer.name)
          .assertIsFocused()
          .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
          .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
          .performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(1, opens) }
      }
    }
  }

  @Test
  fun desktopRowsKeepCompleteMetadataAndMouseActivationAtDoubleTextSize() {
    Locale.setDefault(Locale.FRANCE)
    for (width in listOf(390f, 1100f)) {
      runSkikoComposeUiTest(size = Size(width, 844f), density = Density(1f, 2f)) {
        var opens = 0
        val beer =
          Beer.empty.copy(
            name = "La grande bière de la maison",
            tagline = "Une bière légère aux notes de citron.",
            styleName = "Blonde",
            breweryName = "Le Moulin",
            abv = 4.875,
            ibu = 21.0,
            availability = true,
          )
        setContent {
          BillionBeersTheme(darkTheme = false) { desktopHost.beerRow(beer) { opens++ } }
        }
        val file = File("build/qa/catalog-row-${width.toInt()}.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        for (text in
          listOf(beer.name, beer.tagline, "Blonde · Le Moulin", "Alcool: 4,875%  ·  IBU: 21")) {
          onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed().performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
          ) { getLayout ->
            val layouts = mutableListOf<TextLayoutResult>()
            getLayout(layouts)
            val layout = layouts.single()
            assertTrue("Clipped height for $text", !layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
              assertTrue("Ellipsis in $text", !layout.isLineEllipsized(line))
              val lineWidth = layout.getLineRight(line) - layout.getLineLeft(line)
              assertTrue("Clipped line in $text", lineWidth <= layout.size.width + 1f)
            }
          }
        }
        onNodeWithText(beer.name)
          .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Disponible"))
          .assert(!hasText("Disponible"))
          .assert(!hasText("Aucune image"))
          .performMouseInput { click() }
        runOnIdle { assertEquals(1, opens) }
      }
    }
  }

  @Test
  fun backAndFavoriteButtonsExposeLabelsRolesAndUpdatedState() {
    checkDetailButtons(Size(390f, 844f))
    checkDetailButtons(Size(1100f, 800f))
  }

  private fun checkDetailButtons(size: Size) =
    runSkikoComposeUiTest(size = size) {
      var beer by mutableStateOf(Beer.empty.copy(name = "QA accessibility beer"))
      var backClicks = 0
      setContent {
        SharedBeerDetailContent(
          beer = beer,
          strings = detailStrings(desktopHost.formatMetric),
          onBackClick = { backClicks++ },
          onToggleAvailability = {},
          onToggleFavorite = { beer = beer.copy(isFavorite = !beer.isFavorite) },
          backIcon = desktopHost.backIcon,
          favoriteIcon = desktopHost.favoriteIcon,
          imageContent = desktopHost.imageContent,
          animationsDisabled = true,
        )
      }

      onAllNodesWithContentDescription("Back").assertCountEquals(1)
      onNodeWithContentDescription("Back")
        .assertIsDisplayed()
        .assertHasClickAction()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .performClick()
      runOnIdle { assertEquals(1, backClicks) }

      for ((label, selected) in
        listOf("Add to favorites" to false, "Remove from favorites" to true)) {
        onAllNodesWithContentDescription(label).assertCountEquals(1)
        onNodeWithContentDescription(label)
          .assertIsDisplayed()
          .assertHasClickAction()
          .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
          .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected))
          .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
          .performClick()
      }
      onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
      runOnIdle { assertEquals(false, beer.isFavorite) }
    }
}
