@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.simtop.billionbeers.storage.browser

import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.FilterPresetCapacityReachedException
import com.simtop.billionbeers.storage.api.StoredBeer
import com.simtop.billionbeers.storage.api.StoredFilterPreset
import com.simtop.billionbeers.storage.api.StoredPagingState
import kotlin.JsFun
import kotlin.js.JsString
import kotlin.js.Promise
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

@JsFun("""
(name, version, operation, payload) => new Promise((resolve, reject) => {
  const operationDefinitions = {
    readBeerById: {mode: 'readonly', stores: ['beers']},
    readBeers: {mode: 'readonly', stores: ['beers']},
    readPaging: {mode: 'readonly', stores: ['paging_state']},
    readPresets: {mode: 'readonly', stores: ['filter_presets']},
    countPaging: {mode: 'readonly', stores: ['paging_state']},
    count: {mode: 'readonly', stores: ['beers']},
    insertAll: {mode: 'readwrite', stores: ['beers']},
    cacheBeersForDetail: {mode: 'readwrite', stores: ['beers']},
    insertPage: {mode: 'readwrite', stores: ['beers', 'paging_state']},
    upsertAvailability: {mode: 'readwrite', stores: ['beers']},
    upsertFavorite: {mode: 'readwrite', stores: ['beers']},
    savePreset: {mode: 'readwrite', stores: ['filter_presets']},
    renamePreset: {mode: 'readwrite', stores: ['filter_presets']},
    deletePreset: {mode: 'readwrite', stores: ['filter_presets']},
    deleteAll: {mode: 'readwrite', stores: ['beers', 'paging_state']},
  };
  if (!Object.prototype.hasOwnProperty.call(operationDefinitions, operation)) {
    reject(new Error('Unknown IndexedDB operation: ' + operation));
    return;
  }
  const definition = operationDefinitions[operation];
  const request = indexedDB.open(name, version);
  let openSettled = false;
  const failOpen = (error) => {
    if (openSettled) return;
    openSettled = true;
    reject(error || new Error('IndexedDB open failed'));
  };
  request.onupgradeneeded = () => {
    const db = request.result;
    if (!db.objectStoreNames.contains('beers')) db.createObjectStore('beers', {keyPath: 'id'});
    if (!db.objectStoreNames.contains('paging_state')) db.createObjectStore('paging_state', {keyPath: 'surface'});
    if (!db.objectStoreNames.contains('filter_presets')) db.createObjectStore('filter_presets', {keyPath: 'id'});
  };
  request.onblocked = () => failOpen(new Error('IndexedDB open blocked'));
  request.onerror = () => failOpen(request.error || new Error('IndexedDB open failed'));
  request.onsuccess = () => {
    if (openSettled) {
      try { request.result.close(); } catch (_) {}
      return;
    }
    openSettled = true;
    const db = request.result;
    db.onversionchange = () => db.close();
    const stores = definition.stores;
    let tx = null;
    let beers = null;
    let paging = null;
    let presets = null;
    let result = 'null';
    let settled = false;
    const close = () => { try { db.close(); } catch (_) {} };
    const finishRead = (value) => { result = JSON.stringify(value); };
    const finishMutation = (committedBeers = [], committedPaging = null, cleared = false, presetCapacityReached = false) => {
      result = JSON.stringify({beers: committedBeers, paging: committedPaging, cleared, presetCapacityReached});
    };
    const fail = (error) => {
      if (settled) return;
      settled = true;
      try { if (tx) tx.abort(); } catch (_) {}
      close();
      reject(error || new Error('IndexedDB operation failed'));
    };
    try {
      tx = db.transaction(stores, definition.mode);
      beers = stores.includes('beers') ? tx.objectStore('beers') : null;
      paging = stores.includes('paging_state') ? tx.objectStore('paging_state') : null;
      presets = stores.includes('filter_presets') ? tx.objectStore('filter_presets') : null;
      tx.onerror = () => fail(tx.error || new Error('IndexedDB transaction failed'));
      tx.onabort = () => fail(tx.error || new Error('IndexedDB transaction aborted'));
      tx.oncomplete = () => {
        if (settled) return;
        settled = true;
        close();
        resolve(result);
      };
      if (operation === 'readBeerById') {
        const request = beers.get(payload);
        request.onsuccess = () => finishRead(request.result || null);
        request.onerror = () => fail(request.error);
      } else if (operation === 'readBeers') {
        const request = beers.getAll();
        request.onsuccess = () => {
          const rows = request.result;
          rows.sort((a, b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id));
          finishRead(rows);
        };
        request.onerror = () => fail(request.error);
      } else if (operation === 'readPaging') {
        const request = paging.get(payload);
        request.onsuccess = () => finishRead(request.result || null);
        request.onerror = () => fail(request.error);
      } else if (operation === 'readPresets') {
        const request = presets.getAll();
        request.onsuccess = () => {
          request.result.sort((a, b) => (b.updatedAt - a.updatedAt) || a.name.localeCompare(b.name) || a.id.localeCompare(b.id));
          finishRead(request.result);
        };
        request.onerror = () => fail(request.error);
      } else if (operation === 'savePreset') {
        const input = JSON.parse(payload);
        // Keep tuple lookup and write in this transaction so concurrent saves serialize here.
        const existingPresetsRequest = presets.getAll();
        existingPresetsRequest.onsuccess = () => {
          const existingPresets = existingPresetsRequest.result;
          const existingByContents = existingPresets.find(preset =>
            preset.name === input.name &&
            preset.search === input.search &&
            preset.styleId === input.styleId &&
            preset.breweryId === input.breweryId
          );
          const existingById = existingPresets.find(preset => preset.id === input.id);
          const existing = existingByContents || existingById;
          if (!existing && existingPresets.length >= 10) {
            finishMutation([], null, false, true);
            return;
          }
          presets.put({...input, id: existing ? existing.id : input.id});
          finishMutation();
        };
        existingPresetsRequest.onerror = () => fail(existingPresetsRequest.error);
      } else if (operation === 'renamePreset') {
        const input = JSON.parse(payload);
        const request = presets.get(input.id);
        request.onsuccess = () => {
          if (!request.result) {
            finishMutation();
            return;
          }
          presets.put({...request.result, name: input.name, updatedAt: input.updatedAt});
          finishMutation();
        };
        request.onerror = () => fail(request.error);
      } else if (operation === 'deletePreset') {
        presets.delete(payload);
        finishMutation();
      } else if (operation === 'countPaging') {
        const request = paging.count();
        request.onsuccess = () => finishRead(request.result);
        request.onerror = () => fail(request.error);
      } else if (operation === 'count') {
        const request = beers.count();
        request.onsuccess = () => finishRead(request.result);
        request.onerror = () => fail(request.error);
      } else if (operation === 'deleteAll') {
        beers.clear();
        paging.clear();
        finishMutation([], null, true);
      } else if (operation === 'insertAll') {
        const rows = JSON.parse(payload);
        const ids = [...new Set(rows.map(row => row.id))];
        const existingById = Object.create(null);
        const committedRows = [];
        let remaining = ids.length;
        const mergeRows = () => {
          rows.forEach(row => {
            const existing = existingById[row.id] || {};
            const merged = {
              ...existing,
              ...row,
              availability: existing.id == null ? row.availability : existing.availability,
              isFavorite: existing.id == null ? row.isFavorite : existing.isFavorite,
              isInCatalog: existing.id == null
                ? row.isInCatalog
                : (existing.isInCatalog !== false || row.isInCatalog),
            };
            beers.put(merged);
            existingById[row.id] = merged;
            committedRows.push(merged);
          });
          finishMutation(committedRows);
        };
        if (remaining === 0) {
          mergeRows();
        } else {
          ids.forEach(id => {
            const request = beers.get(id);
            request.onsuccess = () => {
              existingById[id] = request.result || null;
              remaining -= 1;
              if (remaining === 0) mergeRows();
            };
            request.onerror = () => fail(request.error);
          });
        }
      } else if (operation === 'cacheBeersForDetail') {
        const rows = JSON.parse(payload);
        const ids = [...new Set(rows.map(row => row.id))];
        const existingById = Object.create(null);
        const committedRows = [];
        let remaining = ids.length;
        const mergeRows = () => {
          rows.forEach(row => {
            const existing = existingById[row.id] || {};
            const merged = {
              ...existing,
              ...row,
              availability: existing.id == null ? row.availability : existing.availability,
              isFavorite: existing.id == null ? row.isFavorite : existing.isFavorite,
              isInCatalog: existing.id == null ? false : existing.isInCatalog !== false,
              catalogPage: existing.catalogPage ?? null,
              catalogIndex: existing.catalogIndex ?? null,
            };
            beers.put(merged);
            existingById[row.id] = merged;
            committedRows.push(merged);
          });
          finishMutation(committedRows);
        };
        if (remaining === 0) {
          mergeRows();
        } else {
          ids.forEach(id => {
            const request = beers.get(id);
            request.onsuccess = () => {
              existingById[id] = request.result || null;
              remaining -= 1;
              if (remaining === 0) mergeRows();
            };
            request.onerror = () => fail(request.error);
          });
        }
      } else if (operation === 'upsertAvailability' || operation === 'upsertFavorite') {
        const incoming = JSON.parse(payload);
        const existingRequest = beers.get(incoming.id);
        existingRequest.onsuccess = () => {
          const existing = existingRequest.result;
          const committed = existing
            ? {
              ...existing,
              ...(operation === 'upsertAvailability'
                ? {availability: incoming.availability}
                : {isFavorite: incoming.isFavorite}),
            }
            : {...incoming, isInCatalog: false};
          beers.put(committed);
          finishMutation([committed]);
        };
        existingRequest.onerror = () => fail(existingRequest.error);
      } else if (operation === 'insertPage') {
        const input = JSON.parse(payload);
        const pagingRequest = paging.get(input.surface);
        pagingRequest.onsuccess = () => {
          const previous = pagingRequest.result || {};
          const existingTotal = previous.totalCount ?? null;
          const incomingNext = input.nextKey;
          const previousNext = previous.nextKey;
          const nextKey = previous.isComplete
            ? (incomingNext == null ? previousNext : incomingNext)
            : (
                previousNext == null || (incomingNext != null && incomingNext > previousNext)
                  ? incomingNext
                  : previousNext
              );
          const isComplete = incomingNext == null || input.beers.length === 0;
          const beerRequests = input.beers.map(row => beers.get(row.id));
          let remaining = beerRequests.length;
          const existingRows = Object.create(null);
          const committedPaging = {
            surface: input.surface,
            nextKey,
            isComplete,
            totalCount: input.totalCount ?? existingTotal,
            refreshedAt: Date.now(),
          };
          const commitPage = () => {
            if (input.surface.startsWith('catalog:')) {
              const bookmarks = paging.openCursor();
              bookmarks.onsuccess = event => {
                const cursor = event.target.result;
                if (!cursor) return;
                if (cursor.key.startsWith('catalog:') && cursor.key !== input.surface) cursor.delete();
                cursor.continue();
              };
              bookmarks.onerror = () => fail(bookmarks.error);
            }
            const committedRows = [];
            const firstIndexById = Object.create(null);
            input.beers.forEach((row, index) => {
              if (firstIndexById[row.id] == null) firstIndexById[row.id] = index;
            });
            input.beers.forEach(row => {
              const existing = existingRows[row.id] || {};
              const pageKey = input.pageKey;
              const isCatalogPage = input.surface.startsWith('catalog:') && Number.isInteger(pageKey);
              const keepEarlierPosition =
                isCatalogPage && existing.catalogPage != null && existing.catalogPage < pageKey;
              const catalogPage = isCatalogPage && !keepEarlierPosition ? pageKey : existing.catalogPage;
              const catalogIndex = isCatalogPage && !keepEarlierPosition
                ? firstIndexById[row.id]
                : existing.catalogIndex;
              const committed = {
                ...existing,
                ...row,
                availability: existing.id == null ? row.availability : existing.availability,
                isFavorite: existing.id == null ? row.isFavorite : existing.isFavorite,
                isInCatalog: existing.id == null
                  ? input.surface.startsWith('catalog:')
                  : (existing.isInCatalog !== false || input.surface.startsWith('catalog:')),
                catalogPage,
                catalogIndex,
              };
              beers.put(committed);
              existingRows[row.id] = committed;
              committedRows.push(committed);
            });
            paging.put(committedPaging);
            finishMutation(committedRows, committedPaging);
          };
          if (remaining === 0) {
            commitPage();
          } else {
            beerRequests.forEach((request, index) => {
              request.onsuccess = () => {
                existingRows[input.beers[index].id] = request.result || {};
                remaining -= 1;
                if (remaining === 0) commitPage();
              };
              request.onerror = () => fail(request.error);
            });
          }
        };
        pagingRequest.onerror = () => fail(pagingRequest.error);
      } else {
        fail(new Error('Unsupported IndexedDB operation: ' + operation));
      }
    } catch (error) { fail(error); }
  };
})
""")
private external fun executeIndexedDb(
  databaseName: String,
  version: Int,
  operation: String,
  payload: String,
): Promise<JsString>

@JsFun("""
(name, source, callback) => {
  const listeners = globalThis.__billionBeersStorageListeners || (globalThis.__billionBeersStorageListeners = new Map());
  const id = (globalThis.__billionBeersStorageListenerId || 0) + 1;
  globalThis.__billionBeersStorageListenerId = id;
  const channelName = 'billionbeers-storage:' + name;
  let channel = null;
  let onMessage = null;
  let onStorage = null;
  let onVisibility = null;
  let onPageShow = null;
  const notify = (eventSource) => {
    if (eventSource !== source) callback();
  };
  if (typeof BroadcastChannel !== 'undefined') {
    try {
      channel = new BroadcastChannel(channelName);
      onMessage = event => notify(event.data && event.data.source);
      channel.addEventListener('message', onMessage);
    } catch (_) {
      channel = null;
    }
  }
  if (!channel && typeof window !== 'undefined') {
    onStorage = event => {
      if (event.key !== channelName) return;
      let eventSource = null;
      try { eventSource = JSON.parse(event.newValue || '{}').source; } catch (_) {}
      notify(eventSource);
    };
    window.addEventListener('storage', onStorage);
  }
  if (typeof document !== 'undefined') {
    onVisibility = () => {
      if (document.visibilityState === 'visible') callback();
    };
    document.addEventListener('visibilitychange', onVisibility);
  }
  if (typeof window !== 'undefined') {
    onPageShow = () => callback();
    window.addEventListener('pageshow', onPageShow);
  }
  listeners.set(id, {channel, onMessage, onStorage, onVisibility, onPageShow, channelName});
  return id;
}
""")
private external fun registerInvalidationListener(databaseName: String, source: String, callback: () -> Unit): Int

@JsFun("""
(name, source) => {
  const channelName = 'billionbeers-storage:' + name;
  const message = {source};
  let published = false;
  if (typeof BroadcastChannel !== 'undefined') {
    try {
      const channel = new BroadcastChannel(channelName);
      channel.postMessage(message);
      channel.close();
      published = true;
    } catch (_) {}
  }
  if (!published && typeof localStorage !== 'undefined') {
    localStorage.setItem(channelName, JSON.stringify(message));
    localStorage.removeItem(channelName);
  }
}
""")
private external fun publishInvalidation(databaseName: String, source: String)

@JsFun("""
() => {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  } catch (_) {}
  const random = Math.random().toString(36).slice(2);
  return 'storage-' + Date.now() + '-' + random;
}
""")
private external fun createInvalidationSource(): JsString

@JsFun("""
(id) => {
  const listeners = globalThis.__billionBeersStorageListeners;
  const entry = listeners && listeners.get(id);
  if (!entry) return;
  if (entry.channel) {
    entry.channel.removeEventListener('message', entry.onMessage);
    entry.channel.close();
  }
  if (typeof window !== 'undefined' && entry.onStorage) {
    window.removeEventListener('storage', entry.onStorage);
  }
  if (typeof document !== 'undefined' && entry.onVisibility) {
    document.removeEventListener('visibilitychange', entry.onVisibility);
  }
  if (typeof window !== 'undefined' && entry.onPageShow) {
    window.removeEventListener('pageshow', entry.onPageShow);
  }
  listeners.delete(id);
}
""")
private external fun unregisterInvalidationListener(listenerId: Int)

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
  private val invalidationSource = createInvalidationSource().toString()
  private val listenerId = registerInvalidationListener(databaseName, invalidationSource) {
    scope.launch {
      initialized.await()
      refresh()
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
      liveStorages[databaseName]
        ?.filter { it !== this && !it.closed }
        ?.forEach { peer -> peer.scope.launch { peer.refresh() } }
      publishInvalidation(databaseName, invalidationSource)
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
    executeIndexedDb(databaseName, DATABASE_VERSION, operation.wireName, payload).await().toString()

  private suspend fun execute(operation: IndexedDbMutationOperation, payload: String): String =
    executeIndexedDb(databaseName, DATABASE_VERSION, operation.wireName, payload).await().toString()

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

  private suspend fun refresh() {
    refreshMutex.withLock {
      if (closed) return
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
