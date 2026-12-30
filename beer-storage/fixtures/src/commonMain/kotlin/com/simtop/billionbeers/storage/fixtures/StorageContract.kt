package com.simtop.billionbeers.storage.fixtures

import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.StoredBeer
import com.simtop.billionbeers.storage.api.StoredPagingState
import kotlinx.coroutines.flow.first

/** Each call opens the same isolated store and closes it before returning, even on failure. */
fun interface StorageFactory {
  suspend fun withStorage(block: suspend (BeersStorage) -> Unit)
}

private const val CATALOG = "catalog:en"

private fun beer(id: String, name: String) =
  StoredBeer(
    id = id,
    name = name,
    tagline = "",
    description = "",
    imageUrl = "",
    abv = 0.0,
    ibu = 0.0,
    foodPairing = emptyList(),
  )

private fun <T> expect(field: String, expected: T, actual: T) {
  check(expected == actual) { "$field expected <$expected>, got <$actual>" }
}

suspend fun StorageFactory.verifyDetailCache() {
  val first = beer("z", "Zulu").copy(availability = false, isFavorite = true)
  val second = beer("a", "Alpha")
  val detail = beer("query", "Query")
  lateinit var bookmark: StoredPagingState

  suspend fun verify(storage: BeersStorage) {
    expect("updated fields and local flags", first.copy(name = "Updated"), storage.getBeerById(first.id))
    expect("detail lookup", detail, storage.getBeerById(detail.id))
    expect("row count", 3, storage.count())
    expect("catalog count", 2, storage.countCatalogEntries())
    expect("catalog order", listOf(first.id, second.id), storage.observeCatalogBeers().first().map { it.id })
    expect("bookmark after detail write", bookmark, storage.getPagingState(CATALOG))
  }

  withStorage { storage ->
    storage.insertPage(listOf(first, second), CATALOG, nextKey = 3, totalCount = 50, pageKey = 2)
    bookmark = checkNotNull(storage.getPagingState(CATALOG))
    storage.cacheBeersForDetail(listOf(beer(first.id, "Updated"), detail))
    verify(storage)
  }
  withStorage { verify(it) }
}

suspend fun StorageFactory.verifyCatalogGrowth() {
  val first = beer("1", "First")
  lateinit var complete: StoredPagingState
  withStorage { storage ->
    storage.insertPage(listOf(first), CATALOG, nextKey = 2, totalCount = 50)
    storage.insertPage(listOf(beer("50", "Last")), CATALOG, nextKey = null, totalCount = 50)
    complete = checkNotNull(storage.getPagingState(CATALOG))
    expect("terminal page", true, complete.isComplete)
    expect("retained cursor", 2, complete.nextKey)
    expect("original total", 50, complete.totalCount)
  }
  withStorage { storage ->
    expect("durable completion", complete, storage.getPagingState(CATALOG))
    storage.insertPage(listOf(first), CATALOG, nextKey = 2, totalCount = 60)
    val refreshed = checkNotNull(storage.getPagingState(CATALOG))
    expect("growth reopens paging", false, refreshed.isComplete)
    expect("refresh cursor", 2, refreshed.nextKey)
    expect("updated total", 60, refreshed.totalCount)
  }
}
