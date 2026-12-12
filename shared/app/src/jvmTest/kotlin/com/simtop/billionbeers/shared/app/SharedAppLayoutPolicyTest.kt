package com.simtop.billionbeers.shared.app

import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.testing.domain.FakeBeersPagerFactory
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.billionbeers.testing.domain.FakeSavedFilterPresetsRepository
import com.simtop.core.core.DefaultCoroutineDispatcherProvider
import com.simtop.navigation.contract.PortableRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SharedAppLayoutPolicyTest {

  @Test
  fun classifiesAvailableWidthIntoStableShellBands() {
    assertEquals(SharedAppWidthClass.Compact, classifySharedAppWidth(599.dp))
    assertEquals(SharedAppWidthClass.Medium, classifySharedAppWidth(600.dp))
    assertEquals(SharedAppWidthClass.Medium, classifySharedAppWidth(839.dp))
    assertEquals(SharedAppWidthClass.Expanded, classifySharedAppWidth(840.dp))
  }

  @Test
  fun usesNavigationRailForExpandedTopLevelDestinations() {
    val navigationRoutes =
      listOf(PortableRoute.BeersList, PortableRoute.Favorites, PortableRoute.SavedFilterPresets)

    assertFalse(shouldShowNavigationRail(839.dp, PortableRoute.BeersList, navigationRoutes))
    assertTrue(shouldShowNavigationRail(840.dp, PortableRoute.BeersList, navigationRoutes))
    assertTrue(shouldShowNavigationRail(1000.dp, PortableRoute.Favorites, navigationRoutes))
    assertTrue(
      shouldShowNavigationRail(1000.dp, PortableRoute.SavedFilterPresets, navigationRoutes)
    )
    assertFalse(shouldShowNavigationRail(1000.dp, PortableRoute.BeersSearch, navigationRoutes))
  }

  @Test
  fun returnsTypedPanesOnlyForExpandedCatalogDetailStacks() {
    val navigation = navigation()
    val catalog = assertIs<ListEntry>(navigation.current)

    assertNull(resolveExpandedCatalogDetailPanes(840.dp, emptyList()))
    assertNull(resolveExpandedCatalogDetailPanes(1000.dp, emptyList()))
    assertNull(resolveExpandedCatalogDetailPanes(1000.dp, navigation.entries))

    navigation.navigate(PortableRoute.BeerDetail("beer-1"))
    val firstDetail = assertIs<DetailEntry>(navigation.current)
    val expandedPanes = resolveExpandedCatalogDetailPanes(840.dp, navigation.entries)
    assertSame(catalog, expandedPanes?.catalog)
    assertSame(firstDetail, expandedPanes?.detail)
    assertNull(resolveExpandedCatalogDetailPanes(839.dp, navigation.entries))
    assertSame(firstDetail, navigation.current)
    assertFalse(firstDetail.isClosed)

    assertTrue(navigation.pop())
    assertSame(catalog, navigation.current)
    assertTrue(firstDetail.isClosed)
  }

  @Test
  fun rejectsFavoritesAndMixedCatalogStacks() {
    val favorites = navigation(PortableRoute.Favorites)
    assertIs<FavoritesEntry>(favorites.current)
    assertNull(resolveExpandedCatalogDetailPanes(1000.dp, favorites.entries))
    favorites.navigate(PortableRoute.BeerDetail("beer-1"))
    assertNull(resolveExpandedCatalogDetailPanes(1000.dp, favorites.entries))

    val navigation = navigation()
    navigation.navigate(PortableRoute.BeersSearch)
    navigation.navigate(PortableRoute.BeerDetail("beer-1"))
    assertNull(resolveExpandedCatalogDetailPanes(1000.dp, navigation.entries))
  }

  @Test
  fun returnsTheMostRecentDetailWithoutRecreatingEntries() {
    val navigation = navigation()
    val catalog = assertIs<ListEntry>(navigation.current)
    navigation.navigate(PortableRoute.BeerDetail("beer-1"))
    val firstDetail = assertIs<DetailEntry>(navigation.current)
    navigation.navigate(PortableRoute.BeerDetail("beer-2"))
    val currentDetail = assertIs<DetailEntry>(navigation.current)

    val panes = resolveExpandedCatalogDetailPanes(1000.dp, navigation.entries)

    assertSame(catalog, panes?.catalog)
    assertSame(currentDetail, panes?.detail)
    assertFalse(firstDetail.isClosed)
  }

  private fun navigation(
    initialRoute: PortableRoute = PortableRoute.BeersList
  ): SharedAppNavigationState {
    val repository = FakeBeersRepository()
    return SharedAppNavigationState(
      repository = repository,
      catalogMetadataRepository = repository,
      savedFilterPresetsRepository = FakeSavedFilterPresetsRepository(),
      pagerFactory = FakeBeersPagerFactory(repository),
      coroutineDispatcher = DefaultCoroutineDispatcherProvider(),
      initialRoute = initialRoute,
    )
  }
}
