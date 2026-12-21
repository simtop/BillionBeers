package com.simtop.billionbeers.shared.presentation

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.core.core.CommonUiState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class CachedSearchTest {
  private val porter = Beer.empty.copy(id = "z", name = "Café 5%", styleName = "Porter")
  private val lager =
    Beer.empty.copy(id = "a", name = "Gold", breweryName = "CAFÉ_Nord", styleName = "Lager")
  private val detail =
    Beer.empty.copy(
      id = "b",
      name = "Café",
      styleName = "PORTER",
      isFavorite = true,
      availability = false,
    )

  @Test
  fun literalTermsAndStyleFiltersPreserveOrderAndDetailFlags() = runTest {
    val repository = FakeBeersRepository(listOf(porter, lager))
    repository.setPagingNextKey("catalog:en", 7)
    repository.cacheBeersForDetail(listOf(detail))

    suspend fun matches(term: String?, style: String? = null): List<Beer> {
      val query = BeersQuery(search = term, styleId = style?.let { "style-1" })
      val result = repository.cachedSearch(query, style).first()
      assertTrue(result is CommonUiState.Success)
      return result.data.items
    }

    assertEquals(listOf(porter, lager, detail), matches("caFÉ"))
    assertEquals(emptyList(), matches("cafe"))
    assertEquals(listOf(porter), matches("%"))
    assertEquals(listOf(lager), matches("_"))
    assertEquals(listOf(porter, detail), matches("ort"))
    assertEquals(listOf(porter, detail), matches(null, "porter"))
    assertEquals(listOf(lager), matches("nord", "LAGER"))
    assertEquals(emptyList(), matches("nord", "porter"))
    assertEquals(listOf(porter, lager), repository.observeCatalogBeers().first())
    assertEquals(7, repository.pagingNextKey("catalog:en"))
  }

  @Test
  fun stoppingAfterFirstResultCancelsTheStorageObserver() = runTest {
    val repository = FakeBeersRepository()
    var closed = false
    repository.setBeersObservationFlow(
      flow {
        try {
          emit(listOf(porter))
          awaitCancellation()
        } finally {
          closed = true
        }
      }
    )
    repository.cachedSearch(BeersQuery(search = "port")).first()
    assertTrue(closed)
  }
}
