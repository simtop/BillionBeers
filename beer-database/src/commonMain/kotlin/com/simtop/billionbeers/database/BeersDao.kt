package com.simtop.billionbeers.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.simtop.billionbeers.database.models.BeerDbModel
import com.simtop.billionbeers.database.models.BeerLocalFlagsDbModel
import com.simtop.billionbeers.database.models.PagingStateDbModel
import com.simtop.billionbeers.database.models.SavedFilterPresetDbModel
import com.simtop.billionbeers.storage.api.FilterPresetCapacityReachedException
import com.simtop.billionbeers.storage.api.MAX_STORED_FILTER_PRESETS
import com.simtop.billionbeers.storage.api.StoredFavoriteBeerPreview
import kotlinx.coroutines.flow.Flow

private const val SEARCH_BATCH_SIZE = 900

internal data class SearchRow(
  val position: Long,
  val name: String,
  val breweryName: String,
  val styleName: String,
)

@Dao
abstract class BeersDao {

  @Query("SELECT * FROM beers") abstract fun getAllBeers(): Flow<List<BeerDbModel>>

  @Query(
    "SELECT rowid AS position, name, brewery_name AS breweryName, style_name AS styleName " +
      "FROM beers ORDER BY rowid"
  )
  internal abstract suspend fun searchRows(): List<SearchRow>

  @Query("SELECT * FROM beers WHERE rowid IN (:positions) ORDER BY rowid")
  internal abstract suspend fun beersAt(positions: List<Long>): List<BeerDbModel>

  // Keep rowids local to one snapshot. Both reads follow the original table scan order.
  @Transaction
  internal open suspend fun matchingBeers(
    matches: (name: String, breweryName: String, styleName: String) -> Boolean
  ): List<BeerDbModel> {
    val positions =
      searchRows().mapNotNull { row ->
        row.position.takeIf { matches(row.name, row.breweryName, row.styleName) }
      }
    return positions.chunked(SEARCH_BATCH_SIZE).flatMap { beersAt(it) }
  }

  @Query("SELECT * FROM beers WHERE id = :id")
  abstract suspend fun getBeerById(id: String): BeerDbModel?

  @Query("SELECT id, availability, is_favorite FROM beers WHERE id IN (:ids)")
  abstract fun observeLocalFlags(ids: List<String>): Flow<List<BeerLocalFlagsDbModel>>

  @Query(
    "SELECT * FROM beers WHERE is_in_catalog = 1 " +
      "ORDER BY catalog_page IS NULL, catalog_page, catalog_index, name, id"
  )
  abstract fun getCatalogBeers(): Flow<List<BeerDbModel>>

  @Query("SELECT * FROM beers WHERE is_favorite = 1 ORDER BY name, id")
  abstract fun getFavoriteBeers(): Flow<List<BeerDbModel>>

  @Query(
    "SELECT id, name, image_url AS imageUrl, availability FROM beers " +
      "WHERE is_favorite = 1 ORDER BY name, id LIMIT :limit"
  )
  abstract fun getFavoritePreviews(limit: Int): Flow<List<StoredFavoriteBeerPreview>>

  @Query("SELECT * FROM filter_presets ORDER BY updated_at DESC, name, id")
  abstract fun getFilterPresets(): Flow<List<SavedFilterPresetDbModel>>

  @Query("SELECT COUNT(id) FROM filter_presets") abstract suspend fun getFilterPresetCount(): Int

  @Query("SELECT id FROM filter_presets WHERE id = :id")
  abstract suspend fun findFilterPresetId(id: String): String?

  @Query(
    """
    SELECT id FROM filter_presets
    WHERE name = :name AND search IS :search AND style_id IS :styleId AND brewery_id IS :breweryId
    LIMIT 1
    """
  )
  abstract suspend fun findFilterPresetIdByContents(
    name: String,
    search: String?,
    styleId: String?,
    breweryId: String?,
  ): String?

  @Upsert abstract suspend fun upsertFilterPreset(preset: SavedFilterPresetDbModel)

  @Transaction
  open suspend fun saveFilterPreset(preset: SavedFilterPresetDbModel) {
    // Room serializes this lookup and write in one transaction. Concurrent saves of the same
    // logical preset therefore converge on the existing row even if their callers generated
    // different candidate ids.
    val existingId =
      findFilterPresetIdByContents(
        preset.name,
        preset.search,
        preset.styleId,
        preset.breweryId,
      ) ?: findFilterPresetId(preset.id)
    if (existingId == null) {
      if (getFilterPresetCount() >= MAX_STORED_FILTER_PRESETS) {
        throw FilterPresetCapacityReachedException()
      }
    }
    upsertFilterPreset(if (existingId == null) preset else preset.copy(id = existingId))
  }

  @Query("UPDATE filter_presets SET name = :name, updated_at = :updatedAt WHERE id = :id")
  abstract suspend fun renameFilterPreset(id: String, name: String, updatedAt: Long): Int

  @Query("DELETE FROM filter_presets WHERE id = :id")
  abstract suspend fun deleteFilterPreset(id: String): Int

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  abstract suspend fun insertIgnoringConflicts(beers: List<BeerDbModel>): List<Long>

  // Simple insertAll if we don't need pull to refresh
  //    @Insert(onConflict = OnConflictStrategy.REPLACE)
  //    abstract suspend fun insertAll(beers: List<BeerDbModel>)

  // Pull-to-refresh update that deliberately omits the availability column: the server's
  // `available`
  // only seeds a row on first insert, and a user's later edit is authoritative and must survive.
  // Room binds each updated column separately so local flags are excluded from the write.
  @Suppress("LongParameterList")
  @Query(
    """
        UPDATE beers
        SET
        name = :name,
        tagline = :tagline,
        description = :description,
        image_url = :imageUrl,
        abv = :abv,
        ibu = :ibu,
        food_pairing = :foodPairing,
        style_name = :styleName,
        brewery_name = :breweryName,
        srm = :srm,
        released_year = :releasedYear,
        min_serving_temperature = :minServingTemperature,
        max_serving_temperature = :maxServingTemperature,
        fermentation_method = :fermentationMethod,
        ingredients = :ingredients,
        recommended_glasses = :recommendedGlasses,
        is_in_catalog = is_in_catalog OR :isInCatalog,
        catalog_page = CASE
          WHEN :catalogPage IS NOT NULL AND (catalog_page IS NULL OR catalog_page >= :catalogPage)
          THEN :catalogPage ELSE catalog_page END,
        catalog_index = CASE
          WHEN :catalogPage IS NOT NULL AND (catalog_page IS NULL OR catalog_page >= :catalogPage)
          THEN :catalogIndex ELSE catalog_index END
        WHERE id = :id
        """
  )
  abstract suspend fun updateBeerDetails(
    id: String,
    name: String,
    tagline: String,
    description: String,
    imageUrl: String,
    abv: Double,
    ibu: Double,
    foodPairing: String,
    styleName: String,
    breweryName: String,
    srm: Int?,
    releasedYear: Int?,
    minServingTemperature: Int?,
    maxServingTemperature: Int?,
    fermentationMethod: String,
    ingredients: String,
    recommendedGlasses: String,
    isInCatalog: Boolean,
    catalogPage: Int?,
    catalogIndex: Int?,
  )

  @Transaction
  open suspend fun insertAll(beers: List<BeerDbModel>) {
    upsertBeers(beers, isInCatalog = true)
  }

  @Transaction
  open suspend fun cacheBeersForDetail(beers: List<BeerDbModel>) {
    upsertBeers(beers, isInCatalog = false)
  }

  private suspend fun upsertBeers(
    beers: List<BeerDbModel>,
    isInCatalog: Boolean,
    pageKey: Int? = null,
  ) {
    val catalogPage = pageKey.takeIf { isInCatalog }
    val firstIndexById = mutableMapOf<String, Int>()
    val catalogBeers = beers.mapIndexed { index, beer ->
      beer.copy(
        isInCatalog = isInCatalog,
        catalogPage = catalogPage,
        catalogIndex = catalogPage?.let { firstIndexById.getOrPut(beer.id) { index } },
      )
    }
    val results = insertIgnoringConflicts(catalogBeers)
    for (i in results.indices) {
      if (results[i] == -1L) {
        val beer = catalogBeers[i]
        updateBeerDetails(
          beer.id,
          beer.name,
          beer.tagline,
          beer.description,
          beer.imageUrl,
          beer.abv,
          beer.ibu,
          beer.foodPairing,
          beer.styleName,
          beer.breweryName,
          beer.srm,
          beer.releasedYear,
          beer.minServingTemperature,
          beer.maxServingTemperature,
          beer.fermentationMethod,
          beer.ingredients,
          beer.recommendedGlasses,
          isInCatalog,
          beer.catalogPage,
          beer.catalogIndex,
        )
      }
    }
  }

  @Query(
    """
        UPDATE beers
        SET
        availability = :availability
        WHERE id = :primaryKey
        """
  )
  abstract suspend fun updateBeer(primaryKey: String, availability: Boolean): Int

  /**
   * A user's availability edit. Usually the row is already cached and this is a plain column
   * update, but a beer reached through a query surface (search/browse) may not be in the table yet
   * - then the zero-row update falls back to inserting the full row, so the edit is persisted
   *   instead of silently matching nothing. Once the row exists, the keyed upsert's
   *   availability-preserving rule protects the edit from later catalog fetches like any other.
   */
  @Transaction
  open suspend fun upsertAvailability(beer: BeerDbModel) {
    if (updateBeer(beer.id, beer.availability) == 0) {
      insertIgnoringConflicts(listOf(beer.copy(isInCatalog = false)))
    }
  }

  @Query("UPDATE beers SET is_favorite = :isFavorite WHERE id = :id")
  abstract suspend fun updateFavorite(id: String, isFavorite: Boolean): Int

  @Transaction
  open suspend fun upsertFavorite(beer: BeerDbModel) {
    if (updateFavorite(beer.id, beer.isFavorite) == 0) {
      insertIgnoringConflicts(listOf(beer.copy(isInCatalog = false)))
    }
  }

  @Query("DELETE FROM beers") abstract suspend fun deleteAll()

  @Query("SELECT COUNT(id) FROM beers") abstract suspend fun getCount(): Int

  @Query("SELECT COUNT(id) FROM beers WHERE is_in_catalog = 1")
  abstract suspend fun getCatalogCount(): Int

  @Query("SELECT * FROM paging_state WHERE surface = :surface")
  abstract suspend fun getPagingState(surface: String): PagingStateDbModel?

  // Distinguishes a legacy pre-paging_state cache (rows, zero bookmarks) from a cache whose
  // bookmarks all belong to other surfaces (a language switch).
  @Query("SELECT COUNT(surface) FROM paging_state") abstract suspend fun countPagingStates(): Int

  @Upsert abstract suspend fun upsertPagingState(state: PagingStateDbModel)

  // Catalog rows are shared across languages, so rewriting them makes every other language's
  // bookmark unsafe. Keep the active surface's bookmark and force other languages to refresh.
  @Query("DELETE FROM paging_state WHERE surface LIKE 'catalog:%' AND surface != :surface")
  abstract suspend fun deleteOtherCatalogPagingStates(surface: String)

  /**
   * Writes a fetched page and its paging bookmark atomically, so [PagingStateDbModel.nextKey] can
   * never point past — or short of — the rows actually stored (the PR #57 divergence class).
   * [nextKey] is merged monotonically: a refresh re-fetching page 1 (`nextKey = 2`) must not rewind
   * a warm partial cache that already reached a later page, so the stored value only ever advances.
   * A null incoming [nextKey] records a completed surface while retaining the last positive key for
   * diagnostics. A later successful refresh with a continuation reopens a completed surface.
   */
  @Suppress("LongParameterList") // The page and its bookmark are committed together.
  @Transaction
  open suspend fun insertPage(
    beers: List<BeerDbModel>,
    surface: String,
    nextKey: Int?,
    totalCount: Int?,
    refreshedAt: Long,
    pageKey: Int? = null,
  ) {
    upsertBeers(beers, isInCatalog = surface.startsWith("catalog:"), pageKey = pageKey)
    if (surface.startsWith("catalog:")) deleteOtherCatalogPagingStates(surface)
    val existing = getPagingState(surface)
    upsertPagingState(
      PagingStateDbModel(
        surface = surface,
        nextKey =
          if (existing?.isComplete == true) nextKey ?: existing.nextKey
          else listOfNotNull(existing?.nextKey, nextKey).maxOrNull(),
        totalCount = totalCount ?: existing?.totalCount,
        refreshedAt = refreshedAt,
        isComplete = nextKey == null || beers.isEmpty(),
      )
    )
  }
}
