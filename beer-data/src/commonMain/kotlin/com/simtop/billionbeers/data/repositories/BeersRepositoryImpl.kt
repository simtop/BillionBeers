package com.simtop.billionbeers.data.repositories

import com.simtop.billionbeers.data.mappers.BeersMapper
import com.simtop.billionbeers.domain.errors.FetchBeersError
import com.simtop.billionbeers.domain.errors.MutateFilterPresetError
import com.simtop.billionbeers.domain.errors.SaveFilterPresetError
import com.simtop.billionbeers.domain.errors.UpdateAvailabilityError
import com.simtop.billionbeers.domain.errors.UpdateFavoriteError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeerLocalFlags
import com.simtop.billionbeers.domain.models.BeerPage
import com.simtop.billionbeers.domain.models.BeerStyle
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.models.Brewery
import com.simtop.billionbeers.domain.models.CatalogCacheStatus
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.domain.repositories.BeerCatalogMetadataRepository
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.domain.repositories.PagingCompletion
import com.simtop.billionbeers.domain.repositories.SavedFilterPresetsRepository
import com.simtop.billionbeers.network.remotesources.BeersRemoteSource
import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.FilterPresetCapacityReachedException
import com.simtop.core.core.CachePolicy
import com.simtop.core.core.Either
import com.simtop.core.core.EpochTimeProvider
import com.simtop.core.core.LanguageProvider
import com.simtop.core.core.Logger
import com.simtop.core.core.SystemEpochTimeProvider
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException

@SingleIn(AppScope::class)
@Inject
class BeersRepositoryImpl(
  private val beersRemoteSource: BeersRemoteSource,
  private val beersStorage: BeersStorage,
  private val beersMapper: BeersMapper,
  private val languageProvider: LanguageProvider,
  private val logger: Logger,
  private val epochTimeProvider: EpochTimeProvider = SystemEpochTimeProvider(),
) : BeersRepository, BeerCatalogMetadataRepository, SavedFilterPresetsRepository {

  override suspend fun getBeersPageFromApi(
    page: Int,
    query: BeersQuery,
    languageCode: String?,
  ): BeerPage {
    val requestLanguage =
      languageCode
        ?: withFetchDiagnostics(logger, FetchFailureOrigin.REMOTE) {
          languageProvider.currentLanguageCode()
        }
    val remotePage =
      withFetchDiagnostics(logger, FetchFailureOrigin.REMOTE) {
        beersRemoteSource.getListOfBeers(
          page,
          query.search,
          query.styleId,
          query.breweryId,
          requestLanguage,
        )
      }
    return withFetchDiagnostics(logger, FetchFailureOrigin.MAPPING) {
      BeerPage(
        items =
          remotePage.items.map { item ->
            if (item.id.isNullOrBlank()) {
              throw SerializationException("Beer page contains an item without an ID")
            }
            beersMapper.fromBeersApiResponseItemToBeer(item, requestLanguage)
          },
        totalCount = remotePage.totalCount,
      )
    }
  }

  override suspend fun getBeerStyles(): Either<FetchBeersError, List<BeerStyle>> = fetchClassified {
    val styles =
      withFetchDiagnostics(logger, FetchFailureOrigin.REMOTE) {
        beersRemoteSource.getTypologies()
      }
    withFetchDiagnostics(logger, FetchFailureOrigin.MAPPING) {
      styles.map { beersMapper.fromTypologyToBeerStyle(it) }
    }
  }

  override suspend fun getBreweries(): Either<FetchBeersError, List<Brewery>> = fetchClassified {
    val breweries =
      withFetchDiagnostics(logger, FetchFailureOrigin.REMOTE) {
        beersRemoteSource.getBreweries()
      }
    withFetchDiagnostics(logger, FetchFailureOrigin.MAPPING) {
      breweries.map { beersMapper.fromBreweryApiResponseItemToBrewery(it) }
    }
  }

  /**
   * Unpaged fetches have no pager to classify their errors, so the repository does it - with the
   * same shared mapping the pager paths use.
   */
  @Suppress("TooGenericExceptionCaught")
  private inline fun <T> fetchClassified(fetch: () -> T): Either<FetchBeersError, T> =
    try {
      Either.Right(fetch())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Either.Left(e.toFetchBeersError())
    }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun updateAvailability(beer: Beer): Either<UpdateAvailabilityError, Unit> {
    return try {
      // Upsert, not update: a beer reached through search/browse may not be in the catalog cache
      // yet, and a zero-row UPDATE would silently drop the user's edit.
      beersStorage.upsertAvailability(beersMapper.fromBeerToStoredBeer(beer))
      Either.Right(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Either.Left(UpdateAvailabilityError.Unknown(e))
    }
  }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun updateFavorite(beer: Beer): Either<UpdateFavoriteError, Unit> {
    return try {
      beersStorage.upsertFavorite(beersMapper.fromBeerToStoredBeer(beer))
      Either.Right(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Either.Left(UpdateFavoriteError.Unknown(e))
    }
  }

  override suspend fun insertAllToDB(beers: List<Beer>) =
    beersStorage.insertAll(beers.map { beersMapper.fromBeerToStoredBeer(it) })

  override suspend fun cacheBeersForDetail(beers: List<Beer>) {
    if (beers.isEmpty()) return
    val storedBeers =
      withFetchDiagnostics(logger, FetchFailureOrigin.MAPPING) {
        beers.map { beersMapper.fromBeerToStoredBeer(it) }
      }
    withFetchDiagnostics(logger, FetchFailureOrigin.STORAGE) {
      beersStorage.cacheBeersForDetail(storedBeers)
    }
  }

  override suspend fun insertPage(
    beers: List<Beer>,
    surface: String,
    nextKey: Int?,
    totalCount: Int?,
    pageKey: Int?,
  ) {
    val storedBeers =
      withFetchDiagnostics(logger, FetchFailureOrigin.MAPPING) {
        beers.map { beersMapper.fromBeerToStoredBeer(it) }
      }
    withFetchDiagnostics(logger, FetchFailureOrigin.STORAGE) {
      beersStorage.insertPage(storedBeers, surface, nextKey, totalCount, pageKey)
    }
  }

  override suspend fun pagingNextKey(surface: String): Int? =
    beersStorage.getPagingState(surface)?.nextKey

  override suspend fun pagingCompletionTotal(surface: String) =
    beersStorage
      .getPagingState(surface)
      ?.takeIf { it.isComplete }
      ?.let { PagingCompletion(it.totalCount) }

  override suspend fun catalogCacheStatus(policy: CachePolicy): CatalogCacheStatus {
    if (beersStorage.countCatalogEntries() == 0) return CatalogCacheStatus.Empty
    val state = beersStorage.getPagingState(catalogSurface(languageProvider.currentLanguageCode()))
    return when {
      // No bookmark for this language: either a legacy cache from before paging_state existed
      // (age unknowable -> treat as stale) or bookmarks that all belong to another language.
      state == null ->
        if (beersStorage.countPagingStates() == 0) CatalogCacheStatus.Stale
        else CatalogCacheStatus.LanguageMismatch
      epochTimeProvider.epochMillis() - state.refreshedAt > policy.staleAfter.inWholeMilliseconds ->
        CatalogCacheStatus.Stale
      else -> CatalogCacheStatus.Fresh
    }
  }

  override fun observeSavedFilterPresets(): Flow<List<SavedFilterPreset>> =
    beersStorage.observeSavedFilterPresets().map { presets ->
      presets.map { preset ->
        SavedFilterPreset(
          id = preset.id,
          name = preset.name,
          query = BeersQuery(preset.search, preset.styleId, preset.breweryId),
          updatedAt = preset.updatedAt,
        )
      }
    }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun saveFilterPreset(
    preset: SavedFilterPreset
  ): Either<SaveFilterPresetError, Unit> =
    try {
      beersStorage.saveFilterPreset(
        com.simtop.billionbeers.storage.api.StoredFilterPreset(
          id = preset.id,
          name = preset.name,
          search = preset.query.search,
          styleId = preset.query.styleId,
          breweryId = preset.query.breweryId,
          updatedAt = preset.updatedAt,
        )
      )
      Either.Right(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (_: FilterPresetCapacityReachedException) {
      Either.Left(SaveFilterPresetError.CapacityReached)
    } catch (e: Exception) {
      Either.Left(SaveFilterPresetError.Unknown(e))
    }

  override suspend fun renameFilterPreset(id: String, name: String, updatedAt: Long) =
    mutateFilterPreset {
      beersStorage.renameFilterPreset(id, name, updatedAt)
    }

  override suspend fun deleteFilterPreset(id: String) = mutateFilterPreset {
    beersStorage.deleteFilterPreset(id)
  }

  @Suppress("TooGenericExceptionCaught")
  private suspend inline fun mutateFilterPreset(
    mutation: () -> Unit
  ): Either<MutateFilterPresetError, Unit> =
    try {
      mutation()
      Either.Right(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Either.Left(MutateFilterPresetError.Unknown(e))
    }

  override fun observeBeers(): Flow<List<Beer>> =
    beersStorage.observeBeers().map { list ->
      list.map { beersMapper.fromStoredBeerToBeer(it) }
    }

  override fun observeMatchingBeers(
    matches: (name: String, breweryName: String, styleName: String) -> Boolean
  ): Flow<List<Beer>> =
    beersStorage.observeMatchingBeers(matches).map { beers ->
      beers.map(beersMapper::fromStoredBeerToBeer)
    }

  override fun observeLocalFlags(ids: Set<String>): Flow<List<BeerLocalFlags>> =
    beersStorage.observeLocalFlags(ids).map { flags ->
      flags.map { BeerLocalFlags(it.id, it.availability, it.isFavorite) }
    }

  override fun observeFavoriteBeers(): Flow<List<Beer>> =
    beersStorage.observeFavoriteBeers().map { list ->
      list.map { beersMapper.fromStoredBeerToBeer(it) }
    }

  override fun observeFavoritePreviews(limit: Int) =
    beersStorage.observeFavoritePreviews(limit).map { previews ->
      previews.map {
        com.simtop.billionbeers.domain.models.FavoriteBeerPreview(
          it.id,
          it.name,
          it.imageUrl,
          it.availability,
        )
      }
    }

  override suspend fun getAllBeersFromDB() = observeBeers().first()

  override suspend fun getBeerById(id: String): Beer? =
    beersStorage.getBeerById(id)?.let(beersMapper::fromStoredBeerToBeer)

  override suspend fun countDBEntries() = beersStorage.count()

  override suspend fun countCatalogDBEntries() = beersStorage.countCatalogEntries()

  override fun observeCatalogBeers(): Flow<List<Beer>> =
    beersStorage.observeCatalogBeers().map { beers ->
      beers.map { beersMapper.fromStoredBeerToBeer(it) }
    }
}
