package com.simtop.billionbeers.storage.browser

import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.FilterPresetCapacityReachedException
import com.simtop.billionbeers.storage.api.StoredBeer
import com.simtop.billionbeers.storage.api.StoredFilterPreset
import com.simtop.billionbeers.storage.api.StoredPagingState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private enum class IndexedDbReadOperation(val wireName: String) {
  BeerById("readBeerById"),
  Beers("readBeers"),
  PagingState("readPaging"),
  Presets("readPresets"),
  PagingCount("countPaging"),
  BeerCount("count"),
}

private enum class IndexedDbMutationOperation(
  val wireName: String,
  val refreshSnapshotAfterMutation: Boolean = false,
) {
  InsertAll("insertAll"),
  CacheBeersForDetail("cacheBeersForDetail"),
  InsertPage("insertPage"),
  UpsertAvailability("upsertAvailability"),
  UpsertFavorite("upsertFavorite"),
  SavePreset("savePreset", refreshSnapshotAfterMutation = true),
  RenamePreset("renamePreset", refreshSnapshotAfterMutation = true),
  DeletePreset("deletePreset", refreshSnapshotAfterMutation = true),
  DeleteAll("deleteAll"),
}

@Serializable
private data class BeerRecord(
  val id: String,
  val name: String,
  val tagline: String,
  val description: String,
  val imageUrl: String,
  val abv: Double,
  val ibu: Double,
  val foodPairing: List<String>,
  val availability: Boolean,
  val isFavorite: Boolean,
  val styleName: String,
  val breweryName: String,
  val srm: Int?,
  val releasedYear: Int?,
  val minServingTemperature: Int?,
  val maxServingTemperature: Int?,
  val fermentationMethod: String,
  val ingredients: List<String>,
  val recommendedGlasses: List<String>,
  val isInCatalog: Boolean = true,
  val catalogPage: Int? = null,
  val catalogIndex: Int? = null,
)

@Serializable
private data class PresetRecord(
  val id: String,
  val name: String,
  val search: String?,
  val styleId: String?,
  val breweryId: String?,
  val updatedAt: Long,
)

@Serializable
private data class PagingRecord(
  val surface: String,
  val nextKey: Int?,
  val totalCount: Int?,
  val refreshedAt: Long,
  val isComplete: Boolean = false,
)

@Serializable
private data class MutationRecord(
  val beers: List<BeerRecord> = emptyList(),
  val paging: PagingRecord? = null,
  val cleared: Boolean = false,
  val presetCapacityReached: Boolean = false,
)

private val json = Json { ignoreUnknownKeys = true }
private val liveStorages = mutableMapOf<String, MutableSet<IndexedDbBeersStorage>>()

class IndexedDbBeersStorage(
  private val databaseName: String = DEFAULT_DATABASE_NAME,
) : BeersStorage {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val writeMutex = Mutex()
  private val refreshMutex = Mutex()
  private val beersState = MutableStateFlow<List<StoredBeer>>(emptyList())
  private val catalogBeersState = MutableStateFlow<List<StoredBeer>>(emptyList())
  private val catalogBeerIds = MutableStateFlow<Set<String>>(emptySet())
  private val catalogPositions = MutableStateFlow<Map<String, CatalogPosition>>(emptyMap())
  private val favoritesState = MutableStateFlow<List<StoredBeer>>(emptyList())
  private val presetsState = MutableStateFlow<List<StoredFilterPreset>>(emptyList())
  private val initialized = CompletableDeferred<Unit>()
  private var closed = false
  private val invalidationSource = createInvalidationSource()
  private val listenerId = registerInvalidationListener(databaseName, invalidationSource, ::invalidate)

  private fun invalidate(flagId: String) {
    scope.launch {
      initialized.await()
      refresh(flagId)
    }
  }

  init {
    liveStorages.getOrPut(databaseName) { mutableSetOf() }.add(this)
    scope.launch {
      try {
        refresh()
        initialized.complete(Unit)
      } catch (error: Throwable) {
        initialized.completeExceptionally(error)
      }
    }
  }

  override fun observeBeers(): Flow<List<StoredBeer>> = initializedFlow(beersState)

  override suspend fun getBeerById(id: String): StoredBeer? =
    read(IndexedDbReadOperation.BeerById, id)
      .takeUnless { it == "null" }
      ?.let { json.decodeFromString<BeerRecord>(it).toStored() }

  override fun observeCatalogBeers(): Flow<List<StoredBeer>> = initializedFlow(catalogBeersState)

  override fun observeFavoriteBeers(): Flow<List<StoredBeer>> = initializedFlow(favoritesState)

  override fun observeSavedFilterPresets(): Flow<List<StoredFilterPreset>> = initializedFlow(presetsState)

  suspend fun awaitReady() {
    initialized.await()
  }

  override suspend fun insertAll(beers: List<StoredBeer>) {
    mutate(IndexedDbMutationOperation.InsertAll, json.encodeToString(beers.map(::toRecord)))
  }

  override suspend fun cacheBeersForDetail(beers: List<StoredBeer>) {
    mutate(
      IndexedDbMutationOperation.CacheBeersForDetail,
      json.encodeToString(beers.map(::toRecord)),
    )
  }

  override suspend fun insertPage(
    beers: List<StoredBeer>,
    surface: String,
    nextKey: Int?,
    totalCount: Int?,
    pageKey: Int?,
  ) {
    mutate(
      IndexedDbMutationOperation.InsertPage,
      json.encodeToString(
        InsertPagePayload(beers.map(::toRecord), surface, nextKey, totalCount, pageKey)
      ),
    )
  }

  override suspend fun getPagingState(surface: String): StoredPagingState? =
    read(IndexedDbReadOperation.PagingState, surface)
      .takeUnless { it == "null" }
      ?.let { json.decodeFromString<PagingRecord>(it).toStored() }

  override suspend fun countPagingStates(): Int = read(IndexedDbReadOperation.PagingCount).toInt()

  override suspend fun upsertAvailability(beer: StoredBeer) {
    mutate(IndexedDbMutationOperation.UpsertAvailability, json.encodeToString(toRecord(beer)))
  }

  override suspend fun upsertFavorite(beer: StoredBeer) {
    mutate(IndexedDbMutationOperation.UpsertFavorite, json.encodeToString(toRecord(beer)))
  }

  override suspend fun saveFilterPreset(preset: StoredFilterPreset) {
    validatePreset(preset)
    mutate(IndexedDbMutationOperation.SavePreset, json.encodeToString(preset.toRecord()))
  }

  override suspend fun renameFilterPreset(id: String, name: String, updatedAt: Long) {
    require(id.isNotBlank()) { "Saved filter preset id must not be blank" }
    require(name.isNotBlank()) { "Saved filter preset name must not be blank" }
    require(name.length <= MAX_PRESET_NAME_LENGTH) {
      "Saved filter preset name must be at most $MAX_PRESET_NAME_LENGTH characters"
    }
    require(updatedAt >= 0L) { "Saved filter preset timestamp must not be negative" }
    mutate(
      IndexedDbMutationOperation.RenamePreset,
      json.encodeToString(RenamePresetPayload(id, name, updatedAt)),
    )
  }

  override suspend fun deleteFilterPreset(id: String) {
    require(id.isNotBlank()) { "Saved filter preset id must not be blank" }
    mutate(IndexedDbMutationOperation.DeletePreset, id)
  }

  override suspend fun deleteAll() {
    mutate(IndexedDbMutationOperation.DeleteAll, "null")
  }

  override suspend fun count(): Int = read(IndexedDbReadOperation.BeerCount).toInt()

  override suspend fun countCatalogEntries(): Int {
    initialized.await()
    return catalogBeerIds.value.size
  }

  fun close() {
    if (closed) return
    closed = true
    unregisterInvalidationListener(listenerId)
    liveStorages[databaseName]?.let { peers ->
      peers.remove(this)
      if (peers.isEmpty()) liveStorages.remove(databaseName)
    }
    initialized.completeExceptionally(CancellationException("IndexedDbBeersStorage is closed"))
    scope.coroutineContext.cancel()
  }

  private suspend fun mutate(operation: IndexedDbMutationOperation, payload: String) {
    initialized.await()
    writeMutex.withLock {
      check(!closed) { "IndexedDbBeersStorage is closed" }
      val mutation = json.decodeFromString<MutationRecord>(execute(operation, payload))
      if (mutation.presetCapacityReached) throw FilterPresetCapacityReachedException()
      if (operation.refreshSnapshotAfterMutation) refresh() else applyMutation(mutation)
      val flagId = when (operation) {
        IndexedDbMutationOperation.UpsertAvailability,
        IndexedDbMutationOperation.UpsertFavorite -> mutation.beers.singleOrNull()?.id.orEmpty()
        else -> ""
      }
      liveStorages[databaseName]
        ?.filter { it !== this && !it.closed }
        ?.forEach { peer -> peer.invalidate(flagId) }
      publishInvalidation(databaseName, invalidationSource, flagId)
    }
  }

  private suspend fun read(operation: IndexedDbReadOperation, payload: String = ""): String {
    initialized.await()
    return readFromDatabase(operation, payload)
  }

  private suspend fun readFromDatabase(operation: IndexedDbReadOperation, payload: String): String {
    check(!closed) { "IndexedDbBeersStorage is closed" }
    return execute(operation, payload)
  }

  private suspend fun execute(operation: IndexedDbReadOperation, payload: String): String =
    executeIndexedDb(databaseName, DATABASE_VERSION, operation.wireName, payload)

  private suspend fun execute(operation: IndexedDbMutationOperation, payload: String): String =
    executeIndexedDb(databaseName, DATABASE_VERSION, operation.wireName, payload)

  private fun <T> initializedFlow(state: MutableStateFlow<List<T>>): Flow<List<T>> =
    flow {
      initialized.await()
      emitAll(state.asStateFlow())
    }

  private suspend fun applyMutation(mutation: MutationRecord) {
    refreshMutex.withLock {
      if (closed) return
      if (mutation.cleared) {
        publishSnapshot(emptyList(), catalogIds = emptySet(), positions = emptyMap())
      } else {
        val beersById = beersState.value.associateBy { it.id }.toMutableMap()
        mutation.beers.forEach { beer -> beersById[beer.id] = beer.toStored() }
        val catalogIds = catalogBeerIds.value.toMutableSet()
        mutation.beers.filter(BeerRecord::isInCatalog).forEach { beer -> catalogIds += beer.id }
        val positions = catalogPositions.value.toMutableMap()
        mutation.beers.forEach { beer ->
          if (beer.isInCatalog && beer.catalogPage != null && beer.catalogIndex != null) {
            positions[beer.id] = CatalogPosition(beer.catalogPage, beer.catalogIndex)
          }
        }
        publishSnapshot(beersById.values.toList(), catalogIds = catalogIds, positions = positions)
      }
    }
  }

  // A peer supplies only a hint. Read the committed flags even for delayed or duplicate messages.
  private suspend fun refreshFlags(id: String): Boolean {
    val beers = beersState.value
    val index = beers.indexOfFirst { it.id == id }
    if (index < 0) return false
    val row = try {
      json.decodeFromString<BeerRecord?>(readFromDatabase(IndexedDbReadOperation.BeerById, id))
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      null
    } ?: return false
    val position = catalogPositions.value[id]
    if (row.catalogPage != position?.page || row.catalogIndex != position?.index) return false
    val catalog = catalogBeersState.value
    val catalogIndex = catalog.indexOfFirst { it.id == id }
    if (row.isInCatalog != (catalogIndex >= 0)) return false
    val updated = row.toStored()
    val previous = beers[index]
    if (updated == previous) return true
    if (previous.copy(availability = updated.availability, isFavorite = updated.isFavorite) != updated) return false

    val next = beers.toMutableList().apply { set(index, updated) }
    beersState.value = next
    favoritesState.value = next.filter { it.isFavorite }
    if (catalogIndex >= 0) {
      catalogBeersState.value = catalog.toMutableList().apply { set(catalogIndex, updated) }
    }
    return true
  }

  private suspend fun refresh(flagId: String = "") {
    refreshMutex.withLock {
      if (closed) return
      if (flagId.isNotEmpty() && refreshFlags(flagId)) return
      val records = json.decodeFromString<List<BeerRecord>>(
        readFromDatabase(IndexedDbReadOperation.Beers, "")
      )
      val beers = records.map(BeerRecord::toStored)
      val catalogIds = records.filter(BeerRecord::isInCatalog).mapTo(mutableSetOf(), BeerRecord::id)
      val positions = records.mapNotNull { row ->
        val page = row.catalogPage ?: return@mapNotNull null
        val index = row.catalogIndex ?: return@mapNotNull null
        row.id to CatalogPosition(page, index)
      }.toMap()
      val presets = json.decodeFromString<List<PresetRecord>>(
        readFromDatabase(IndexedDbReadOperation.Presets, "")
      ).map(PresetRecord::toStored)
      publishSnapshot(beers, presets, catalogIds, positions)
    }
  }

  private fun publishSnapshot(
    beers: List<StoredBeer>,
    presets: List<StoredFilterPreset> = presetsState.value,
    catalogIds: Set<String> = catalogBeerIds.value,
    positions: Map<String, CatalogPosition> = catalogPositions.value,
  ) {
    val sortedBeers = beers.sortedWith(compareBy<StoredBeer> { it.name }.thenBy { it.id })
    beersState.value = sortedBeers
    favoritesState.value = sortedBeers.filter { it.isFavorite }
    catalogBeerIds.value = catalogIds
    catalogPositions.value = positions
    catalogBeersState.value =
      beers
        .filter { it.id in catalogIds }
        .sortedWith(
          compareBy<StoredBeer> { positions[it.id]?.page ?: Int.MAX_VALUE }
            .thenBy { positions[it.id]?.index ?: Int.MAX_VALUE }
            .thenBy { it.name }
            .thenBy { it.id }
        )
    presetsState.value = presets.sortedWith(compareByDescending<StoredFilterPreset> { it.updatedAt }.thenBy { it.name }.thenBy { it.id })
  }

  private companion object {
    const val DEFAULT_DATABASE_NAME = "billionbeers"
    const val DATABASE_VERSION = 3
  }
}

@Serializable
private data class RenamePresetPayload(
  val id: String,
  val name: String,
  val updatedAt: Long,
)

@Serializable
private data class InsertPagePayload(
  val beers: List<BeerRecord>,
  val surface: String,
  val nextKey: Int?,
  val totalCount: Int?,
  val pageKey: Int? = null,
)

private data class CatalogPosition(val page: Int, val index: Int)

private const val MAX_PRESET_NAME_LENGTH = 64

private fun validatePreset(preset: StoredFilterPreset) {
  require(preset.id.isNotBlank()) { "Saved filter preset id must not be blank" }
  require(preset.name.isNotBlank()) { "Saved filter preset name must not be blank" }
  require(preset.name.length <= MAX_PRESET_NAME_LENGTH) {
    "Saved filter preset name must be at most $MAX_PRESET_NAME_LENGTH characters"
  }
  require(preset.updatedAt >= 0L) { "Saved filter preset timestamp must not be negative" }
}

private fun StoredFilterPreset.toRecord() =
  PresetRecord(id, name, search, styleId, breweryId, updatedAt)

private fun PresetRecord.toStored() =
  StoredFilterPreset(id, name, search, styleId, breweryId, updatedAt)

private fun toRecord(beer: StoredBeer) = BeerRecord(
  id = beer.id,
  name = beer.name,
  tagline = beer.tagline,
  description = beer.description,
  imageUrl = beer.imageUrl,
  abv = beer.abv,
  ibu = beer.ibu,
  foodPairing = beer.foodPairing,
  availability = beer.availability,
  isFavorite = beer.isFavorite,
  styleName = beer.styleName,
  breweryName = beer.breweryName,
  srm = beer.srm,
  releasedYear = beer.releasedYear,
  minServingTemperature = beer.minServingTemperature,
  maxServingTemperature = beer.maxServingTemperature,
  fermentationMethod = beer.fermentationMethod,
  ingredients = beer.ingredients,
  recommendedGlasses = beer.recommendedGlasses,
  isInCatalog = true,
)

private fun BeerRecord.toStored() = StoredBeer(
  id, name, tagline, description, imageUrl, abv, ibu, foodPairing, availability, isFavorite,
  styleName, breweryName, srm, releasedYear, minServingTemperature, maxServingTemperature,
  fermentationMethod, ingredients, recommendedGlasses,
)

private fun PagingRecord.toStored() =
  StoredPagingState(surface, nextKey, totalCount, refreshedAt, isComplete)
