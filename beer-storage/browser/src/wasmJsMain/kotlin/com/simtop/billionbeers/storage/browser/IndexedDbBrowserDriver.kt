@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.simtop.billionbeers.storage.browser

import kotlin.JsFun
import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.await

internal suspend fun executeIndexedDb(
  databaseName: String,
  version: Int,
  operation: String,
  payload: String,
): String = executeIndexedDbJs(databaseName, version, operation, payload).await().toString()

internal fun registerInvalidationListener(
  databaseName: String,
  source: String,
  callback: (String) -> Unit,
): Int = registerInvalidationListenerJs(databaseName, source) { callback(it.toString()) }

internal fun publishInvalidation(databaseName: String, source: String, flagId: String) =
  publishInvalidationJs(databaseName, source, flagId)

internal fun createInvalidationSource(): String = createInvalidationSourceJs().toString()

internal fun unregisterInvalidationListener(listenerId: Int) =
  unregisterInvalidationListenerJs(listenerId)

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
private external fun executeIndexedDbJs(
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
  const notify = message => {
    if (message && message.source === source) return;
    callback(message && typeof message.source === 'string' && typeof message.flagId === 'string' ? message.flagId : '');
  };
  if (typeof BroadcastChannel !== 'undefined') {
    try {
      channel = new BroadcastChannel(channelName);
      onMessage = event => notify(event.data);
      channel.addEventListener('message', onMessage);
    } catch (_) {
      channel = null;
    }
  }
  if (!channel && typeof window !== 'undefined') {
    onStorage = event => {
      if (event.key !== channelName || event.newValue === null) return;
      let message = null;
      try { message = JSON.parse(event.newValue); } catch (_) {}
      notify(message);
    };
    window.addEventListener('storage', onStorage);
  }
  if (typeof document !== 'undefined') {
    onVisibility = () => {
      if (document.visibilityState === 'visible') callback('');
    };
    document.addEventListener('visibilitychange', onVisibility);
  }
  if (typeof window !== 'undefined') {
    onPageShow = () => callback('');
    window.addEventListener('pageshow', onPageShow);
  }
  listeners.set(id, {channel, onMessage, onStorage, onVisibility, onPageShow, channelName});
  return id;
}
""")
private external fun registerInvalidationListenerJs(databaseName: String, source: String, callback: (JsString) -> Unit): Int

@JsFun("""
(name, source, flagId) => {
  const channelName = 'billionbeers-storage:' + name;
  const message = flagId ? {source, flagId} : {source};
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
private external fun publishInvalidationJs(databaseName: String, source: String, flagId: String)

@JsFun("""
() => {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  } catch (_) {}
  const random = Math.random().toString(36).slice(2);
  return 'storage-' + Date.now() + '-' + random;
}
""")
private external fun createInvalidationSourceJs(): JsString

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
private external fun unregisterInvalidationListenerJs(listenerId: Int)
