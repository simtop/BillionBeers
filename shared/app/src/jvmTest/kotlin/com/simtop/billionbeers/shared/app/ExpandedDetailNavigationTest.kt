package com.simtop.billionbeers.shared.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.testing.domain.FakeBeersPagerFactory
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.billionbeers.testing.domain.FakeSavedFilterPresetsRepository
import com.simtop.core.core.DefaultCoroutineDispatcherProvider
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ExpandedDetailNavigationTest {
  @Test
  fun localizedDestinationsRemainSelectedInCompactAndMedium() =
    runSkikoComposeUiTest(size = Size(1200f, 900f)) {
      val fixture = showNavigationFixture()

      assertSelectedDestination("Catálogo")
      onNodeWithText("Old Catálogo", useUnmergedTree = true).assertIsDisplayed()
      selectDestination("Favoritos")
      onNodeWithText("Sin favoritos").assertIsDisplayed()
      assertSelectedDestination("Favoritos")
      selectDestination("Filtros guardados")
      onNodeWithText(fixture.strings.savedFilters.empty).assertIsDisplayed()
      assertSelectedDestination("Filtros guardados")

      runOnIdle { fixture.width.value = 700.dp }
      assertSelectedDestination("Filtros guardados")
      selectDestination("Favoritos")
      onNodeWithText("Sin favoritos").assertIsDisplayed()
      assertSelectedDestination("Favoritos")
      selectDestination("Catálogo")
      assertSelectedDestination("Catálogo")
    }

  @Test
  fun expandedRailSelectsCatalogParentAndRefreshesHostIconAfterResize() =
    runSkikoComposeUiTest(size = Size(1200f, 900f)) {
      val fixture = showNavigationFixture()
      runOnIdle { fixture.width.value = 1200.dp }

      assertSelectedDestination("Catálogo")
      selectDestination("Favoritos")
      onNodeWithText("Sin favoritos").assertIsDisplayed()
      assertSelectedDestination("Favoritos")
      selectDestination("Filtros guardados")
      onNodeWithText(fixture.strings.savedFilters.empty).assertIsDisplayed()
      assertSelectedDestination("Filtros guardados")
      selectDestination("Catálogo")
      assertSelectedDestination("Catálogo")

      onNodeWithText("Open First beer").performClick()
      onNodeWithText("First beer").assertIsDisplayed()
      assertSelectedDestination("Catálogo")
      onNodeWithText("Open Second beer").performClick()
      onNodeWithText("Second beer").assertIsDisplayed()
      assertSelectedDestination("Catálogo")

      runOnIdle {
        fixture.host.value =
          fixture.host.value.copy(catalogNavigationIcon = { label -> Text("New $label") })
        fixture.width.value = 390.dp
      }
      onNodeWithText("Go back").performClick()
      onNodeWithText("Open First beer").assertIsDisplayed()
      assertSelectedDestination("Catálogo")
      onNodeWithText("New Catálogo", useUnmergedTree = true).assertIsDisplayed()
    }
}

private data class NavigationFixture(
  val width: MutableState<Dp>,
  val host: MutableState<SharedAppHost>,
  val strings: SharedAppStrings,
)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showNavigationFixture(): NavigationFixture {
  val repository =
    FakeBeersRepository(
      listOf(
        Beer.empty.copy(id = "a", name = "First beer"),
        Beer.empty.copy(id = "b", name = "Second beer"),
      )
    )
  val pagerFactory = FakeBeersPagerFactory(repository)
  val presets = FakeSavedFilterPresetsRepository()
  val dispatcher = DefaultCoroutineDispatcherProvider()
  val width = mutableStateOf(390.dp)
  val base = savedFilterStrings("Rename", "Delete")
  val strings =
    base.copy(
      chrome =
        base.chrome.copy(
          list = "Catálogo",
          favorites = "Favoritos",
          savedFilters = "Filtros guardados",
        ),
      favorites = base.favorites.copy(empty = "Sin favoritos"),
    )
  val host =
    mutableStateOf(
      SharedAppHost(
        beerRow = { beer, click ->
          Text("Open ${beer.name}", Modifier.clickable(onClick = click))
        },
        errorContent = { _, _ -> Text("Load error") },
        backIcon = { Text("Go back") },
        favoriteIcon = { _, _ -> Text("Heart") },
        catalogNavigationIcon = { label -> Text("Old $label") },
        favoritesNavigationIcon = { label -> Text("Favorite icon $label") },
        savedFiltersNavigationIcon = { label -> Text("Saved filters icon $label") },
        imageContent = { _, _, _ -> },
      )
    )

  setContent {
    Box(Modifier.width(width.value).fillMaxHeight()) {
      SharedAppShell(
        repository = repository,
        catalogMetadataRepository = repository,
        savedFilterPresetsRepository = presets,
        pagerFactory = pagerFactory,
        coroutineDispatcher = dispatcher,
        strings = strings,
        host = host.value,
      )
    }
  }

  return NavigationFixture(width = width, host = host, strings = strings)
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.assertSelectedDestination(label: String) {
  onNode(hasText(label) and hasClickAction()).assertIsSelected()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.selectDestination(label: String) {
  onNode(hasText(label) and hasClickAction()).performClick()
}
