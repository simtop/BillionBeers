package com.simtop.billionbeers.domain.repositories

import com.simtop.billionbeers.domain.errors.UpdateAvailabilityError
import com.simtop.billionbeers.domain.errors.UpdateFavoriteError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeerLocalFlags
import com.simtop.billionbeers.domain.models.BeerPage
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.models.CatalogCacheStatus
import com.simtop.billionbeers.domain.models.FavoriteBeerPreview
import com.simtop.core.core.CachePolicy
import com.simtop.core.core.Either
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Stateless data accessor for beers. Paging coordination deliberately lives elsewhere (see
 * [BeersPagerFactory]): this interface is bound as an app-scoped singleton, and a process-lifetime
 * instance must not own screen-lifetime state like a page counter.
 */
interface BeersRepository {
  suspend fun countDBEntries(): Int

  fun observeBeers(): Flow<List<Beer>>

  /** Pure text predicate, evaluated in storage order including detail-only beers. */
  fun observeMatchingBeers(
    matches: (name: String, breweryName: String, styleName: String) -> Boolean
  ): Flow<List<Beer>> =
    observeBeers().map { beers ->
      beers.filter { matches(it.name, it.breweryName, it.styleName) }
    }

  /**
   * Observes local-only fields for the requested IDs; implementations may provide a broad fallback.
   */
  fun observeLocalFlags(ids: Set<String>): Flow<List<BeerLocalFlags>> =
    observeBeers().map { beers ->
      beers
        .asSequence()
        .filter { it.id in ids }
        .map { BeerLocalFlags(it.id, it.availability, it.isFavorite) }
        .toList()
    }

  /** Catalog-only view; defaults to all stored rows for backends without surface membership. */
  fun observeCatalogBeers(): Flow<List<Beer>> = observeBeers()

  suspend fun countCatalogDBEntries(): Int = countDBEntries()

  fun observeFavoriteBeers(): Flow<List<Beer>>

  /** Ordered compact favorites, limited before mapping by backends that support it. */
  fun observeFavoritePreviews(limit: Int): Flow<List<FavoriteBeerPreview>> =
    observeFavoriteBeers().map { beers ->
      beers.take(limit).map { FavoriteBeerPreview(it.id, it.name, it.imageUrl, it.availability) }
    }

  suspend fun getAllBeersFromDB(): List<Beer>

  suspend fun getBeerById(id: String): Beer?

  /**
   * Keyed upsert: rows are inserted, or updated column-by-column if the id already exists.
   * [Beer.availability] is treated as local-only: the server does expose an `available` field, but
   * it only *seeds* a row's initial value on first insert. An upsert of freshly fetched beers never
   * overwrites the availability of an existing id, so a locally edited value stays authoritative.
   */
  suspend fun insertAllToDB(beers: List<Beer>)

  /** Caches query results for detail lookup while preserving flags and catalog state. */
  suspend fun cacheBeersForDetail(beers: List<Beer>)

  /**
   * Same keyed upsert as [insertAllToDB], but also records the paging bookmark for [surface] (the
   * resume [nextKey] and [totalCount]) in the *same* transaction, so the pager's position can never
   * diverge from the rows actually stored. [nextKey] is merged monotonically - a refresh
   * re-fetching an earlier page never rewinds a warm cache's bookmark. Catalog writes also
   * invalidate bookmarks for other language surfaces because all languages share the same rows.
   */
  suspend fun insertPage(
    beers: List<Beer>,
    surface: String,
    nextKey: Int?,
    totalCount: Int?,
    pageKey: Int? = null,
  )

  /**
   * The stored resume key for [surface] - the first page not yet cached - or null when no bookmark
   * has been recorded yet (fresh install, or a cache written before paging_state existed). Callers
   * fall back to a row-count estimate in that case.
   */
  suspend fun pagingNextKey(surface: String): Int?

  /** Last known server total when [surface] is durably marked complete, or null otherwise. */
  suspend fun pagingCompletionTotal(surface: String): PagingCompletion? = null

  /**
   * Classifies the catalog cache against the current language and [policy]'s TTL (using the
   * `refreshed_at` recorded with each page write). See [CatalogCacheStatus] for the states and what
   * each asks of the caller.
   */
  suspend fun catalogCacheStatus(policy: CachePolicy = CachePolicy()): CatalogCacheStatus

  suspend fun updateAvailability(beer: Beer): Either<UpdateAvailabilityError, Unit>

  suspend fun updateFavorite(beer: Beer): Either<UpdateFavoriteError, Unit>

  /**
   * Fetches one page from the API, carrying the server total for end-detection and "N of M" UI. The
   * default (all-null) [query] fetches the full catalog; setting search/style/brewery fetches that
   * filtered surface. [languageCode] pins a caller's paging operation to a language. If omitted,
   * the repository captures the active language when the request starts.
   */
  suspend fun getBeersPageFromApi(
    page: Int,
    query: BeersQuery = BeersQuery(),
    languageCode: String? = null,
  ): BeerPage
}

/**
 * Explicit durable end-of-pagination state; the count may be unknown for empty-page termination.
 */
data class PagingCompletion(val totalCount: Int?)
