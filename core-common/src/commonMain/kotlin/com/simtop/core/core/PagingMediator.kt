package com.simtop.core.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class PagingState<out E : Any> {
  data object Idle : PagingState<Nothing>()

  data object Loading : PagingState<Nothing>()

  data object LoadingNextPage : PagingState<Nothing>()

  /**
   * A page loaded successfully. [totalCount] is the server-reported size of the whole result (from
   * `X-Total-Count`), or null when the server didn't report it - the UI can render "N of
   * [totalCount]".
   */
  data class Success(val totalCount: Int? = null) : PagingState<Nothing>()

  /**
   * A page failed to load. [isFirstPage] tells the UI which affordance fits: a full-screen error
   * (nothing is on screen yet) vs. keeping the list and showing a snackbar/footer retry.
   */
  data class Error<out E : Any>(val error: E, val isFirstPage: Boolean) : PagingState<E>()

  /**
   * Every page is loaded. Carries the last [totalCount] the fetch reported (null when the end was
   * found by the empty-page probe on a header-less backend), so a surface whose *first* page is
   * also its last - which never passes through [Success] - can still render its "N results" count.
   */
  data class EndOfPagination(val totalCount: Int? = null) : PagingState<Nothing>()
}

/**
 * One fetched page. The fetch owns key math now (it has the server headers): [nextKey] is the key
 * of the page after this one, or null if this is the last page - letting the mediator end
 * pagination *without* a wasted known-empty fetch. [totalCount] carries `X-Total-Count` through to
 * [PagingState.Success]; both stay nullable so a header-less server falls back to the empty-page
 * probe.
 */
data class PageResult<Key : Any, Value : Any>(
  val items: List<Value>,
  val nextKey: Key?,
  val totalCount: Int? = null,
  /** The key used to fetch this page, when a storage backend needs stable page ordering. */
  val pageKey: Key? = null,
)

/** A completed continuation restored from durable storage, including its last known result size. */
data class StoredPagingCompletion(val totalCount: Int?)

/**
 * A one-shot paging event - something that happened once and must be consumed exactly once (a
 * transient toast), as opposed to [PagingState], which is the current condition and is safe to
 * replay to every new collector. Delivered over a channel, not a [StateFlow], precisely so a
 * config-change re-collect doesn't re-fire it.
 */
sealed class PagingEvent<out E : Any> {
  /**
   * A *subsequent* page (not the first) failed to load. The first-page failure stays in
   * [PagingState.Error] as a full-screen condition; this fires only when there is already a list on
   * screen, so the UI can surface a transient notice while keeping the list and its footer retry.
   */
  data class LoadMoreFailed<out E : Any>(val error: E) : PagingEvent<E>()
}

/**
 * What a screen needs from a paginated source: the accumulated [data], the load [pagingState], the
 * one-shot [events], and the two entry points. Consumers (ViewModels, fakes) depend on this, not on
 * [PagingMediator], so tests can drive paging states directly with a hand-rolled fake.
 *
 * A pager instance holds per-screen state (current page, end-of-list), so it must be owned by the
 * screen's ViewModel - never by an app-scoped singleton shared across screens.
 */
interface Pager<Value : Any, out E : Any> {
  val data: Flow<List<Value>>
  val pagingState: StateFlow<PagingState<E>>

  /** One-shot events (e.g. a failed "load more"); see [PagingEvent]. Cold until collected. */
  val events: Flow<PagingEvent<E>>

  /** Loads (or reloads, acting as refresh) the first page. Waits for any in-flight load. */
  suspend fun loadFirstPage()

  /** Loads the page after the last successfully stored one. No-op if a load is in flight. */
  suspend fun loadNextPage()
}

/**
 * Where fetched pages are written and where [Pager.data] reads from. Implementations own the write
 * semantics, which is exactly where app-specific policy belongs:
 * - [InMemoryPagingStorage] (network-only): [storeFirstPage] swaps the whole list, [append] grows
 *   it.
 * - A database-backed SSOT storage can make [storeFirstPage] a keyed upsert that preserves
 *   local-only columns (e.g. a user-edited flag the API doesn't know about) instead of a
 *   destructive delete-and-reinsert. Such a non-replacing storage must be paired with a
 *   `nextKeyFromStorage` on its [PagingMediator], so the pager's position tracks what the storage
 *   actually holds.
 *
 * One storage instance = one paged surface. [data], both writes, and any storage-derived key must
 * all target the same scoped slice: a second, differently-filtered paged surface (search,
 * favorites) needs its own storage whose queries are keyed by that surface's fetch parameters. Two
 * surfaces must never page one unscoped shared table.
 */
interface PagingStorage<Key : Any, Value : Any> {
  val data: Flow<List<Value>>

  /**
   * The new first page, after a successful initial load or refresh. May be empty. Implementations
   * choose what "store" means - replace everything (in-memory) or merge/upsert into existing rows
   * (DB SSOT); the mediator does not assume [data] equals this page afterwards.
   *
   * The whole [PageResult] is passed, not just the items, so a persistent storage can record the
   * resume key ([PageResult.nextKey]) and [PageResult.totalCount] in the *same* write as the rows -
   * position never diverging from data. In-memory storage ignores that metadata.
   */
  suspend fun storeFirstPage(page: PageResult<Key, Value>)

  /**
   * A successfully fetched subsequent page, including an empty-page end probe when total is
   * unknown.
   */
  suspend fun append(page: PageResult<Key, Value>)
}

/** Network-only storage: pages accumulate in memory and vanish with the pager. */
class InMemoryPagingStorage<Key : Any, Value : Any>(private val keyOf: ((Value) -> Any)? = null) :
  PagingStorage<Key, Value> {
  private val pages = MutableStateFlow<List<Value>>(emptyList())

  override val data: Flow<List<Value>> = pages.asStateFlow()

  override suspend fun storeFirstPage(page: PageResult<Key, Value>) {
    pages.value = distinct(page.items)
  }

  override suspend fun append(page: PageResult<Key, Value>) {
    pages.update { current -> distinct(current + page.items) }
  }

  private fun distinct(items: List<Value>): List<Value> = keyOf?.let(items::distinctBy) ?: items
}

/**
 * A small paging state machine over a remote source. Fetched pages are written to [storage]
 * (defaulting to [InMemoryPagingStorage] for network-only paging; pass a database-backed
 * [PagingStorage] for single-source-of-truth caching).
 *
 * Retry is free by construction: the page key only advances after a successful fetch-and-store, so
 * a failed load-more re-requests the same page. A failed initial load can also be retried through
 * [loadNextPage]; with no stored position it resolves [initialKey] and stores it as a first page.
 *
 * [loadFirstPage] is also refresh: it hands the new first page to [PagingStorage.storeFirstPage]
 * and commits the refreshed position only after the fetch and store succeed. A failed refresh
 * therefore keeps both stored data and the last successful continuation key; another
 * [loadFirstPage] retries the refresh, while [loadNextPage] can continue after the cached pages.
 * Concurrent [loadNextPage] calls (e.g. scroll-spam) collapse into the single in-flight load.
 *
 * ```kotlin
 * val pager: Pager<Beer, FetchBeersError> = PagingMediator(
 *   initialKey = 1,
 *   fetchRemote = { page ->
 *     val res = api.getBeers(page) // items + X-Total-Count
 *     PageResult(res.items, nextKey = if (page * PAGE_SIZE >= res.total) null else page + 1, res.total)
 *   },
 *   classifyError = { it.toFetchBeersError() },
 *   storage = roomBackedStorage, // omit for in-memory paging
 * )
 * ```
 *
 * @param Key The type of the key used for paging (e.g., Int for page number).
 * @param Value The type of the data being paged.
 * @param E The caller's typed error for a failed load, produced from the caught [Throwable] by
 *   [classifyError] - callers get to `when` over real failure modes instead of a raw message.
 * @param fetchRemote Fetches a page and returns a [PageResult]: the items plus the caller-computed
 *   [PageResult.nextKey] (null ends pagination with no extra fetch) and optional total count.
 * @param nextKeyFromStorage Derives the key of the first page *not yet represented in [storage]*
 *   from what storage currently holds (e.g. `rowCount / pageSize + 1`). Required whenever the
 *   storage outlives the pager (a warm cache) or [PagingStorage.storeFirstPage] merges instead of
 *   replacing. Consulted (a) on the first [loadNextPage] when no [loadFirstPage] has run, so "load
 *   more" over pre-existing data doesn't silently re-fetch every stored page from [initialKey], and
 *   (b) after every successful first-page store, so a refresh over a merging storage resumes after
 *   everything stored rather than re-walking pages the storage kept. A refresh itself always
 *   fetches [initialKey]. Without it the mediator assumes storage holds exactly the pages loaded
 *   through it in this session.
 */
class PagingMediator<Key : Any, Value : Any, E : Any>(
  private val initialKey: Key,
  private val fetchRemote: suspend (key: Key) -> PageResult<Key, Value>,
  private val classifyError: (Throwable) -> E,
  private val storage: PagingStorage<Key, Value> = InMemoryPagingStorage(),
  private val nextKeyFromStorage: (suspend () -> Key)? = null,
  private val completionFromStorage: (suspend () -> StoredPagingCompletion?)? = null,
) : Pager<Value, E> {

  private val _pagingState = MutableStateFlow<PagingState<E>>(PagingState.Idle)
  override val pagingState: StateFlow<PagingState<E>> = _pagingState.asStateFlow()

  // Conflated: for a failed "load more" only the latest matters, so a resumed screen shows one
  // toast, not a backlog. trySend never suspends and never fails with this overflow policy.
  private val _events =
    Channel<PagingEvent<E>>(capacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  override val events: Flow<PagingEvent<E>> = _events.receiveAsFlow()

  override val data: Flow<List<Value>> = storage.data

  private val mutex = Mutex()
  private var currentKey: Key? = null
  private var isKeyInitialized = false
  private var isLastPage = false

  override suspend fun loadFirstPage() {
    mutex.withLock { loadPage(initialKey, isFirstPage = true) }
  }

  @Suppress("TooGenericExceptionCaught")
  override suspend fun loadNextPage() {
    if (!mutex.tryLock()) return
    try {
      if (isLastPage) return
      val wasKeyInitialized = isKeyInitialized
      val key =
        if (wasKeyInitialized) {
          currentKey
        } else {
          try {
            completionFromStorage?.invoke()?.let { completion ->
              endPagination(completion.totalCount)
              return
            }
            nextKeyFromStorage?.invoke() ?: initialKey
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            _pagingState.value = PagingState.Error(classifyError(e), isFirstPage = false)
            return
          }
        }
      key?.let {
        val storeAsFirstPage = !wasKeyInitialized && it == initialKey
        val isFirstPage = storeAsFirstPage && nextKeyFromStorage == null
        loadPage(it, isFirstPage, storeAsFirstPage)
      }
    } finally {
      mutex.unlock()
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private suspend fun loadPage(
    key: Key,
    isFirstPage: Boolean,
    storeAsFirstPage: Boolean = isFirstPage,
  ) {
    val previousState = _pagingState.value
    var storageWriteStarted = false
    try {
      _pagingState.value = if (isFirstPage) PagingState.Loading else PagingState.LoadingNextPage

      val result = fetchRemote(key)
      val items = result.items
      storageWriteStarted = true
      if (storeAsFirstPage) storage.storeFirstPage(result) else storage.append(result)

      // Empty-page probe: the fallback end signal when the server reports no total (nextKey stays
      // non-null) - preserves the pre-2.0 behaviour for a header-less backend.
      if (items.isEmpty()) {
        commitPosition(nextKey = null)
        endPagination(result.totalCount)
        return
      }

      // After a first-page store the storage - not the fetched page - is the authority on
      // position: a merging storage may still hold pages beyond the one just fetched. Except when
      // the fetch itself says the first page is also the last (nextKey == null): the total-count
      // math is authoritative about the end, and a row-count estimate from storage (e.g. a
      // sub-page dataset rounding to "page 1 is next") must not resurrect pagination past it.
      val nextKey =
        if (storeAsFirstPage && result.nextKey != null) {
          val completion = completionFromStorage?.invoke()
          if (completion != null) {
            commitPosition(nextKey = null)
            endPagination(completion.totalCount)
            return
          }
          nextKeyFromStorage?.invoke() ?: result.nextKey
        } else {
          result.nextKey
        }
      commitPosition(nextKey)
      if (nextKey == null) {
        endPagination(result.totalCount)
      } else {
        _pagingState.value = PagingState.Success(result.totalCount)
      }
    } catch (e: CancellationException) {
      // A storage write can commit before cancellation propagates. Resolve the bookmark again
      // before fetching another page, and allow that load even if a refresh may have reopened
      // a previously completed list.
      restoreAfterCancellation(storageWriteStarted, storeAsFirstPage, previousState)
      throw e
    } catch (e: Exception) {
      val error = classifyError(e)
      // A subsequent-page failure keeps the list, so it also fires a one-shot event for a transient
      // notice; a first-page failure is the full-screen Error condition and needs no event.
      if (!isFirstPage) _events.trySend(PagingEvent.LoadMoreFailed(error))
      _pagingState.value = PagingState.Error(error, isFirstPage)
    }
  }

  private fun restoreAfterCancellation(
    storageWriteStarted: Boolean,
    storeAsFirstPage: Boolean,
    previousState: PagingState<E>,
  ) {
    val reloadPosition = storageWriteStarted && (storeAsFirstPage || nextKeyFromStorage != null)
    if (reloadPosition) {
      isKeyInitialized = false
      isLastPage = false
    }
    _pagingState.value =
      if (reloadPosition && previousState is PagingState.EndOfPagination) PagingState.Idle
      else previousState
  }

  private fun commitPosition(nextKey: Key?) {
    currentKey = nextKey
    isKeyInitialized = true
    isLastPage = nextKey == null
  }

  private fun endPagination(totalCount: Int?) {
    isLastPage = true
    _pagingState.value = PagingState.EndOfPagination(totalCount)
  }
}
