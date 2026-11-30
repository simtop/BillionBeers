package com.simtop.billionbeers.web

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeerStyle
import com.simtop.billionbeers.domain.models.Brewery
import com.simtop.billionbeers.domain.repositories.BeerCatalogMetadataRepository
import com.simtop.core.core.Either
import com.simtop.navigation.contract.BrowseCategory
import com.simtop.navigation.contract.PortableRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class WebRoutesTest {

  @Test
  fun restoredBrowseRoutesRecoverNamesForColdLinksAndForwardNavigation() = runTest {
    val metadata =
      object : BeerCatalogMetadataRepository {
        override suspend fun getBeerStyles() = Either.Right(listOf(BeerStyle("17", "Porter")))

        override suspend fun getBreweries() =
          Either.Right(listOf(Brewery("23", "Brewery name", "", null, "")))
      }
    suspend fun resolve(hash: String) =
      resolveWebHash(
        hash,
        { kind, id -> findWebBrowseName(metadata, kind, id) },
        { error("Unexpected beer lookup") },
      )
    val style = PortableRoute.BeerBrowseSelection(BrowseCategory.Style("17", "Porter"))
    val brewery = PortableRoute.BeerBrowseSelection(BrowseCategory.Brewery("23", "Brewery name"))
    assertEquals(WebRouteResolution.Ready(style), resolve("#browse/style/17"))
    assertEquals(WebRouteResolution.Ready(brewery), resolve("#browse/brewery/23"))
    val history = WebHistoryFixture(PortableRoute.BeerBrowse)
    history.push(style)
    assertTrue(history.back())
    assertTrue(history.forward())
    assertEquals(WebRouteResolution.Ready(style), resolve(history.currentHash))
  }

  @Test
  fun browseNameFailureFallsBackToIdAndCancellationPropagates() = runTest {
    val expected =
      WebRouteResolution.Ready(PortableRoute.BeerBrowseSelection(BrowseCategory.Style("17", "17")))
    assertEquals(
      expected,
      resolveWebHash("#browse/style/17", { _, _ -> error("offline") }) { null },
    )
    assertEquals(expected, resolveWebHash("#browse/style/17", { _, _ -> null }) { null })
    assertFailsWith<CancellationException> {
      resolveWebHash("#browse/style/17", { _, _ -> throw CancellationException("cancelled") }) {
        null
      }
    }
  }

  @Test
  fun failedCacheReadOpensDetailForRetryAndCancellationPropagates() = runTest {
    assertEquals(
      WebRouteResolution.Ready(PortableRoute.BeerDetail("42")),
      resolveWebHash("#beer/42") { error("read failed") },
    )
    assertFailsWith<CancellationException> {
      resolveWebHash("#beer/42") { throw CancellationException("cancelled") }
    }
  }

  @Test
  fun missingLocalBeerIsAnExplicitOutcome() = runTest {
    val lookups = mutableListOf<String>()
    val resolution =
      resolveWebHash("#beer/beer-42") { id ->
        lookups += id
        null
      }

    assertEquals(WebRouteResolution.MissingBeer("beer-42"), resolution)
    assertEquals(listOf("beer-42"), lookups)
  }

  @Test
  fun cachedBeerResolvesToDetailWithoutChangingItsId() = runTest {
    val beer = Beer.empty.copy(id = "beer-42", name = "Cached beer")
    val resolution = resolveWebHash("#beer/beer-42") { beer }

    assertEquals(WebRouteResolution.Ready(PortableRoute.BeerDetail(beer.id)), resolution)
  }

  @Test
  fun malformedOrNonDetailLinksDoNotLookUpABeer() = runTest {
    for (hash in listOf("#beer/", "#beer/42/extra", "#unknown", "#catalog")) {
      assertEquals(
        WebRouteResolution.Ready(PortableRoute.BeersList),
        resolveWebHash(hash) { error("Unexpected beer lookup for $hash") },
      )
    }
    assertEquals(
      WebRouteResolution.Ready(PortableRoute.Favorites),
      resolveWebHash("#favorites") { error("Unexpected beer lookup") },
    )
  }

  @Test
  fun supportedHashesMapToKnownDestinations() {
    assertEquals(WebRouteDestination.Catalog, parseWebHash(""))
    assertEquals(WebRouteDestination.Catalog, parseWebHash("#catalog"))
    assertEquals(WebRouteDestination.Favorites, parseWebHash("#favorites"))
    assertEquals(WebRouteDestination.Search, parseWebHash("#search"))
    assertEquals(WebRouteDestination.Browse, parseWebHash("#browse"))
    assertEquals(WebRouteDestination.BeerDetail("beer-42"), parseWebHash("#beer/beer-42"))
  }

  @Test
  fun unknownOrIncompleteHashesAreRejected() {
    assertNull(parseWebHash("#beer/"))
    assertNull(parseWebHash("#unknown"))
    assertNull(parseWebHash("https://example.test/#favorites"))
  }

  @Test
  fun browserHistoryBackAndForwardPreserveHashOrdering() {
    val history = WebHistoryFixture(PortableRoute.BeersList)
    history.push(PortableRoute.BeerBrowse)
    history.push(
      PortableRoute.BeerBrowseSelection(
        com.simtop.navigation.contract.BrowseCategory.Style("ipa", "IPA")
      )
    )

    assertEquals("#browse/style/ipa", history.currentHash)
    assertTrue(history.back())
    assertEquals("#browse", history.currentHash)
    assertTrue(history.forward())
    assertEquals("#browse/style/ipa", history.currentHash)
    assertFalse(history.forward())
  }

  @Test
  fun reloadRestoresTheCurrentHashAsTheWebRoot() {
    val history = WebHistoryFixture(PortableRoute.BeersList)
    history.push(PortableRoute.Favorites)
    history.push(PortableRoute.SavedFilterPresets)

    assertEquals(WebRouteDestination.SavedFilters, history.reloadRoot())
  }

  @Test
  fun repeatedRoutesDoNotCreateDuplicateBrowserEntries() {
    val history = WebHistoryFixture(PortableRoute.BeersList)

    history.push(PortableRoute.BeerBrowse)
    history.push(PortableRoute.BeerBrowse)

    assertEquals(2, history.historySize)
    assertEquals("#browse", history.currentHash)
    assertTrue(history.back())
    assertEquals("#catalog", history.currentHash)
  }

  @Test
  fun pushingAfterBackDiscardsForwardHistory() {
    val history = WebHistoryFixture(PortableRoute.BeersList)
    history.push(PortableRoute.Favorites)
    history.push(PortableRoute.SavedFilterPresets)
    history.back()

    history.push(PortableRoute.BeerBrowse)

    assertEquals("#browse", history.currentHash)
    assertFalse(history.forward())
  }

  @Test
  fun malformedHashCannotBecomeARestoredWebRoot() {
    val history = WebHistoryFixture("#browse/style/")

    assertNull(parseWebHash("#browse/style/"))
    assertNull(parseWebHash("#beer/beer-42/extra"))
    assertNull(history.reloadRoot())
  }

  @Test
  fun publicHashesContainOnlyRouteKindAndBeerId() {
    val beer =
      Beer(
        id = "beer-42",
        name = "Fixture",
        tagline = "",
        description = "",
        imageUrl = "",
        abv = 0.0,
        ibu = 0.0,
        foodPairing = emptyList(),
      )
    assertEquals("#catalog", PortableRoute.BeersList.toWebHash())
    assertEquals("#favorites", PortableRoute.Favorites.toWebHash())
    assertEquals("#beer/beer-42", PortableRoute.BeerDetail(beer.id).toWebHash())
  }
}
