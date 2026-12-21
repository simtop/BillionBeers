package com.simtop.billionbeers.database.localsources

import com.simtop.billionbeers.database.BeersDatabase
import com.simtop.billionbeers.database.models.BeerDbModel
import com.simtop.billionbeers.database.models.PagingStateDbModel
import com.simtop.billionbeers.database.models.SavedFilterPresetDbModel
import com.simtop.billionbeers.database.utils.Converters
import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.StoredBeer
import com.simtop.billionbeers.storage.api.StoredBeerLocalFlags
import com.simtop.billionbeers.storage.api.StoredFavoriteBeerPreview
import com.simtop.billionbeers.storage.api.StoredFilterPreset
import com.simtop.billionbeers.storage.api.StoredPagingState
import com.simtop.core.core.EpochTimeProvider
import com.simtop.core.core.SystemEpochTimeProvider
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private const val MAX_PRESET_NAME_LENGTH = 64

@Inject
class BeersLocalSourceImpl(
  private val db: BeersDatabase,
  private val epochTimeProvider: EpochTimeProvider = SystemEpochTimeProvider(),
) : BeersStorage {

  override fun observeBeers(): Flow<List<StoredBeer>> =
    db.beersDao().getAllBeers().map { beers -> beers.map { it.toStoredBeer() } }

  override fun observeMatchingBeers(
    matches: (name: String, breweryName: String, styleName: String) -> Boolean
  ): Flow<List<StoredBeer>> =
    db.invalidationTracker.createFlow("beers").map {
      db.beersDao().matchingBeers(matches).map { it.toStoredBeer() }
    }

  override fun observeLocalFlags(ids: Set<String>): Flow<List<StoredBeerLocalFlags>> =
    if (ids.isEmpty()) flowOf(emptyList())
    else {
      db.beersDao().observeLocalFlags(ids.toList()).map { flags ->
        flags.map { StoredBeerLocalFlags(it.id, it.availability, it.isFavorite) }
      }
    }

  override suspend fun getBeerById(id: String): StoredBeer? =
    db.beersDao().getBeerById(id)?.toStoredBeer()

  override fun observeCatalogBeers(): Flow<List<StoredBeer>> =
    db.beersDao().getCatalogBeers().map { beers -> beers.map { it.toStoredBeer() } }

  override fun observeFavoriteBeers(): Flow<List<StoredBeer>> =
    db.beersDao().getFavoriteBeers().map { beers -> beers.map { it.toStoredBeer() } }

  override fun observeFavoritePreviews(limit: Int): Flow<List<StoredFavoriteBeerPreview>> {
    require(limit >= 0)
    return db.beersDao().getFavoritePreviews(limit)
  }

  override fun observeSavedFilterPresets(): Flow<List<StoredFilterPreset>> =
    db.beersDao().getFilterPresets().map { presets -> presets.map { it.toStoredFilterPreset() } }

  override suspend fun saveFilterPreset(preset: StoredFilterPreset) {
    validatePreset(preset)
    db.beersDao().saveFilterPreset(preset.toDbModel())
  }

  override suspend fun renameFilterPreset(id: String, name: String, updatedAt: Long) {
    require(id.isNotBlank()) { "Saved filter preset id must not be blank" }
    require(name.isNotBlank()) { "Saved filter preset name must not be blank" }
    require(name.length <= MAX_PRESET_NAME_LENGTH) {
      "Saved filter preset name must be at most $MAX_PRESET_NAME_LENGTH characters"
    }
    require(updatedAt >= 0L) { "Saved filter preset timestamp must not be negative" }
    db.beersDao().renameFilterPreset(id, name, updatedAt)
  }

  override suspend fun deleteFilterPreset(id: String) {
    require(id.isNotBlank()) { "Saved filter preset id must not be blank" }
    db.beersDao().deleteFilterPreset(id)
  }

  override suspend fun insertAll(beers: List<StoredBeer>) =
    db.beersDao().insertAll(beers.map { it.toDbModel() })

  override suspend fun cacheBeersForDetail(beers: List<StoredBeer>) =
    db.beersDao().cacheBeersForDetail(beers.map { it.toDbModel() })

  override suspend fun insertPage(
    beers: List<StoredBeer>,
    surface: String,
    nextKey: Int?,
    totalCount: Int?,
    pageKey: Int?,
  ) =
    db
      .beersDao()
      .insertPage(
        beers.map { it.toDbModel() },
        surface,
        nextKey,
        totalCount,
        epochTimeProvider.epochMillis(),
        pageKey,
      )

  override suspend fun getPagingState(surface: String): StoredPagingState? =
    db.beersDao().getPagingState(surface)?.toStoredPagingState()

  override suspend fun countPagingStates() = db.beersDao().countPagingStates()

  override suspend fun upsertAvailability(beer: StoredBeer) =
    db.beersDao().upsertAvailability(beer.toDbModel())

  override suspend fun upsertFavorite(beer: StoredBeer) =
    db.beersDao().upsertFavorite(beer.toDbModel())

  override suspend fun deleteAll() = db.beersDao().deleteAll()

  override suspend fun count() = db.beersDao().getCount()

  override suspend fun countCatalogEntries() = db.beersDao().getCatalogCount()

  private fun validatePreset(preset: StoredFilterPreset) {
    require(preset.id.isNotBlank()) { "Saved filter preset id must not be blank" }
    require(preset.name.isNotBlank()) { "Saved filter preset name must not be blank" }
    require(preset.name.length <= MAX_PRESET_NAME_LENGTH) {
      "Saved filter preset name must be at most $MAX_PRESET_NAME_LENGTH characters"
    }
    require(preset.updatedAt >= 0L) { "Saved filter preset timestamp must not be negative" }
  }

  private fun StoredFilterPreset.toDbModel() =
    SavedFilterPresetDbModel(id, name, search, styleId, breweryId, updatedAt)

  private fun SavedFilterPresetDbModel.toStoredFilterPreset() =
    StoredFilterPreset(id, name, search, styleId, breweryId, updatedAt)

  private fun StoredBeer.toDbModel() =
    BeerDbModel(
      id = id,
      name = name,
      tagline = tagline,
      description = description,
      imageUrl = imageUrl,
      abv = abv,
      ibu = ibu,
      foodPairing = Converters.listToJson(foodPairing),
      availability = availability,
      isFavorite = isFavorite,
      styleName = styleName,
      breweryName = breweryName,
      srm = srm,
      releasedYear = releasedYear,
      minServingTemperature = minServingTemperature,
      maxServingTemperature = maxServingTemperature,
      fermentationMethod = fermentationMethod,
      ingredients = Converters.listToJson(ingredients),
      recommendedGlasses = Converters.listToJson(recommendedGlasses),
    )

  private fun BeerDbModel.toStoredBeer() =
    StoredBeer(
      id = id,
      name = name,
      tagline = tagline,
      description = description,
      imageUrl = imageUrl,
      abv = abv,
      ibu = ibu,
      foodPairing = Converters.jsonToList(foodPairing),
      availability = availability,
      isFavorite = isFavorite,
      styleName = styleName,
      breweryName = breweryName,
      srm = srm,
      releasedYear = releasedYear,
      minServingTemperature = minServingTemperature,
      maxServingTemperature = maxServingTemperature,
      fermentationMethod = fermentationMethod,
      ingredients = Converters.jsonToList(ingredients),
      recommendedGlasses = Converters.jsonToList(recommendedGlasses),
    )

  private fun PagingStateDbModel.toStoredPagingState() =
    StoredPagingState(
      surface = surface,
      nextKey = nextKey,
      totalCount = totalCount,
      refreshedAt = refreshedAt,
      isComplete = isComplete,
    )
}
