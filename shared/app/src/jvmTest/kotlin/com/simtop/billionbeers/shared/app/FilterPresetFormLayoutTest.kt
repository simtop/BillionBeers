package com.simtop.billionbeers.shared.app

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.domain.errors.SaveFilterPresetError
import com.simtop.billionbeers.domain.models.BeerStyle
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.domain.repositories.BeerCatalogMetadataRepository
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.domain.repositories.SavedFilterPresetsRepository
import com.simtop.billionbeers.testing.domain.FakeBeersPagerFactory
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.billionbeers.testing.domain.FakeSavedFilterPresetsRepository
import com.simtop.core.core.DefaultCoroutineDispatcherProvider
import com.simtop.core.core.Either
import com.simtop.navigation.contract.BrowseCategory
import com.simtop.navigation.contract.PortableRoute
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class FilterPresetFormLayoutTest {
  @Test fun catalogFormKeepsItsNameUsableAtDoubleTextSize() = checkForm("catalog")

  @Test fun searchFormKeepsItsNameUsableAndSavesTheActiveQuery() = checkForm("search")

  @Test
  fun styleOnlySearchEnablesSaveAndClear() = checkForm("style", fontScale = 1f, french = false)

  @Test fun browseFormKeepsItsNameUsableAndSavesTheSelectedStyle() = checkForm("browse")

  @Test
  fun compactEnglishFormKeepsTheNameUsable() = checkForm("catalog", fontScale = 1f, french = false)

  @Test
  fun rtlFormKeepsItsNameAndSaveActionUsable() =
    checkForm("catalog", direction = LayoutDirection.Rtl)

  private fun checkForm(
    screen: String,
    fontScale: Float = 2f,
    french: Boolean = true,
    direction: LayoutDirection = LayoutDirection.Ltr,
  ) =
    runSkikoComposeUiTest(size = Size(320f, 844f), density = Density(1f, fontScale)) {
      val backing = FakeBeersRepository()
      backing.beerStyles = Either.Right(listOf(BeerStyle("ipa-style", "IPA")))
      val repository = SavingRepository(backing, FakeSavedFilterPresetsRepository())
      val pagers = FakeBeersPagerFactory(backing)
      val baseStrings = savedFilterStrings("Rename", "Delete")
      val strings =
        baseStrings.copy(
          savedFilters =
            baseStrings.savedFilters.copy(name = if (french) "Nom du filtre" else "Filter name"),
          savedFilterActions =
            baseStrings.savedFilterActions.copy(
              saveFilter = if (french) "Enregistrer le filtre" else "Save"
            ),
          search = baseStrings.search.copy(hint = "Search beers", clearFilters = "Clear filters"),
          chrome =
            baseStrings.chrome.copy(
              list = "Catalog",
              favorites = "Favorites",
              browse = "Browse",
              back = "Back",
            ),
        )
      val route =
        when (screen) {
          "search",
          "style" -> PortableRoute.BeersSearch
          "browse" -> PortableRoute.BeerBrowseSelection(BrowseCategory.Style("ipa-style", "IPA"))
          else -> PortableRoute.BeersList
        }
      setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
          SharedAppShell(
            repository = repository,
            catalogMetadataRepository = repository,
            savedFilterPresetsRepository = repository,
            pagerFactory = pagers,
            coroutineDispatcher = DefaultCoroutineDispatcherProvider(),
            strings = strings,
            initialRoute = route,
            host =
              SharedAppHost(
                beerRow = { _, _ -> },
                errorContent = { _, _ -> Text("Load error") },
                backIcon = { text -> Text(text) },
                favoriteIcon = { _, _ -> },
                imageContent = { _, _, _ -> },
              ),
          )
        }
      }
      if (screen == "style") {
        onNodeWithText(strings.search.clearFilters).assertDoesNotExist()
        onNodeWithTag("style_filter").performClick()
        onNodeWithText("IPA").performClick()
        waitUntil(timeoutMillis = 5_000) {
          pagers.createdQueries.lastOrNull()?.styleId == "ipa-style"
        }
        onNodeWithText(strings.search.clearFilters).assertIsDisplayed()
      }
      if (screen == "search") {
        val inactiveName = onNode(hasSetTextAction() and hasText(strings.savedFilters.name))
        inactiveName.performTextReplacement("Inactive query")
        onNodeWithText(strings.savedFilterActions.saveFilter).assertIsNotEnabled()
        inactiveName.performTextReplacement("")
        onNode(hasSetTextAction() and hasText(strings.search.hint)).performTextReplacement("ipa")
        waitUntil(timeoutMillis = 5_000) { pagers.createdQueries.lastOrNull()?.search == "ipa" }
      }
      System.getenv("FILTER_FORM_QA_DIR")?.let { directory ->
        val file = File(directory, "$screen-$fontScale-$french-$direction.png")
        file.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
      }
      val editor = onNode(hasSetTextAction() and hasText(strings.savedFilters.name))
      editor.assertIsDisplayed().assertWidthIsAtLeast(240.dp)
      val save = onNodeWithText(strings.savedFilterActions.saveFilter)
      save.assertIsDisplayed().assertIsNotEnabled()
      editor.performTextReplacement("  ")
      save.assertIsNotEnabled()
      val longestName = "x".repeat(SavedFilterPreset.MAX_NAME_LENGTH)
      editor.performTextReplacement(longestName)
      editor.performTextReplacement(longestName + "x")
      assertEquals(
        longestName,
        editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
      )
      editor.performTextReplacement("IPA françaises")
      save.performClick()
      waitUntil { repository.attempts.size == 1 }
      assertEquals(
        "IPA françaises",
        editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
      )
      onNodeWithText(strings.savedFilterActions.saveFilterFailed).assertIsDisplayed()
      val feedbackBounds = onNodeWithTag("shell_message").fetchSemanticsNode().boundsInRoot
      assertFalse(
        save.fetchSemanticsNode().boundsInRoot.overlaps(feedbackBounds),
        "Feedback must not cover Save",
      )
      System.getenv("FILTER_FORM_QA_DIR")?.let { directory ->
        val file = File(directory, "$screen-$fontScale-$french-$direction-failed.png")
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
      }
      runOnIdle { repository.succeeds = true }
      save.performClick()
      waitUntil { repository.attempts.size == 2 }
      runOnIdle {
        val query =
          when (screen) {
            "search" -> BeersQuery(search = "ipa")
            "style",
            "browse" -> BeersQuery(styleId = "ipa-style")
            else -> BeersQuery()
          }
        assertEquals(listOf(query, query), repository.attempts.map { it.query })
        assertEquals(
          listOf("IPA françaises", "IPA françaises"),
          repository.attempts.map { it.name },
        )
      }
      assertEquals("", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

  private class SavingRepository(
    private val backing: FakeBeersRepository,
    private val backingSavedFilters: FakeSavedFilterPresetsRepository,
  ) :
    BeersRepository by backing,
    BeerCatalogMetadataRepository by backing,
    SavedFilterPresetsRepository by backingSavedFilters {
    var succeeds = false
    val attempts = mutableListOf<SavedFilterPreset>()

    override suspend fun saveFilterPreset(
      preset: SavedFilterPreset
    ): Either<SaveFilterPresetError, Unit> {
      attempts += preset
      return if (succeeds) backingSavedFilters.saveFilterPreset(preset)
      else Either.Left(SaveFilterPresetError.Unknown(IllegalStateException("fixture failure")))
    }
  }
}
