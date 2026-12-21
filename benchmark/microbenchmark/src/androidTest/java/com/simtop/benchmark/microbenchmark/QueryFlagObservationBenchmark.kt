package com.simtop.benchmark.microbenchmark

import android.os.Debug
import android.util.Log
import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simtop.billionbeers.data.mappers.BeersMapper
import com.simtop.billionbeers.data.repositories.BeersPagerFactoryImpl
import com.simtop.billionbeers.data.repositories.BeersRepositoryImpl
import com.simtop.billionbeers.database.BeersDatabase
import com.simtop.billionbeers.database.localsources.BeersLocalSourceImpl
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.network.models.BeersApiResponseItem
import com.simtop.billionbeers.network.models.BeersPage
import com.simtop.billionbeers.network.remotesources.BeersRemoteSource
import com.simtop.billionbeers.shared.presentation.cachedSearch
import com.simtop.billionbeers.storage.api.BeersStorage
import com.simtop.billionbeers.storage.api.StoredBeer
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.Either
import com.simtop.core.core.LanguageProvider
import com.simtop.core.core.NoOpLogger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QueryFlagObservationBenchmark {
    @get:Rule
    val benchmarkRule = BenchmarkRule()

    @Test
    fun unrelatedFlagUpdateWith250CachedRows() = benchmarkUnrelatedFlagUpdate(250)

    @Test
    fun unrelatedFlagUpdateWith2500CachedRows() = benchmarkUnrelatedFlagUpdate(2_500)

    @Test
    fun unrelatedFlagUpdateWith25000CachedRows() = benchmarkUnrelatedFlagUpdate(25_000)

    private fun benchmarkUnrelatedFlagUpdate(unrelatedRows: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, BeersDatabase::class.java).build()
        val language = LanguageProvider { "en" }
        val logger = NoOpLogger()
        val localSource = BeersLocalSourceImpl(database)
        val repository = repository(localSource, language, logger)
        val pager = BeersPagerFactoryImpl(repository, language, logger)
            .create(BeersQuery(search = "benchmark"))

        try {
            runBlocking {
                Log.i(TAG, "rows=$unrelatedRows seed-start")
                withTimeout(60_000) {
                    localSource.cacheBeersForDetail((1..unrelatedRows).map(::cachedBeer))
                }
                Log.i(TAG, "rows=$unrelatedRows seed-complete")
                withTimeout(60_000) { pager.loadFirstPage() }
                Log.i(TAG, "rows=$unrelatedRows page-complete")
                val initial = withTimeout(60_000) { pager.data.first() }
                check(initial.size == QUERY_RESULT_COUNT)
                Log.i(TAG, "rows=$unrelatedRows initial-emission-complete")

                val unrelatedBeer = checkNotNull(repository.getBeerById("cached-1"))
                val emissions = Channel<List<Beer>>(Channel.UNLIMITED)
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    pager.data.collect(emissions::send)
                }
                try {
                    check(withTimeout(10_000) { emissions.receive() } == initial)
                    Log.i(TAG, "rows=$unrelatedRows collector-ready")

                    var isFavorite = unrelatedBeer.isFavorite
                    var measurementIterations = 0
                    benchmarkRule.measureRepeated {
                        runBlocking {
                            val result = repository.updateFavorite(
                                unrelatedBeer.copy(isFavorite = !isFavorite),
                            )
                            check(result == Either.Right(Unit))
                            isFavorite = !isFavorite

                            val updated = withTimeout(10_000) { emissions.receive() }
                            check(updated == initial)
                            measurementIterations++
                            if (measurementIterations == 1) {
                                Log.i(TAG, "rows=$unrelatedRows first-measurement-complete")
                            }
                        }
                    }
                    Log.i(TAG, "rows=$unrelatedRows benchmark-complete")
                } finally {
                    collector.cancelAndJoin()
                }
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun offlineSearchWith250Rows() = measureOfflineSearch(250)

    @Test
    fun offlineSearchWith2500Rows() = measureOfflineSearch(2_500)

    @Test
    fun offlineSearchWith25000Rows() = measureOfflineSearch(25_000)

    // Independent reads of the same fixture. Cursor traversal includes SQLite and window fills.
    private suspend fun profileReads(database: BeersDatabase, source: BeersStorage, rows: Int) {
        val sqlite = database.openHelper.readableDatabase
        suspend fun sample(stage: String, read: suspend () -> Int) {
            val times = mutableListOf<Long>()
            repeat(WARMUPS + SAMPLE_COUNT) { iteration ->
                val start = System.nanoTime()
                val count = read()
                val elapsed = System.nanoTime() - start
                check(count == rows)
                if (iteration >= WARMUPS) times += elapsed
            }
            times.sort()
            Log.i(TAG, "reads rows=$rows stage=$stage p50Ns=${times[SAMPLE_COUNT / 2 - 1]} " +
                "p90Ns=${times[SAMPLE_COUNT * 9 / 10 - 1]}")
        }
        sample("cursor") {
            sqlite.query("SELECT * FROM beers").use { cursor ->
                var count = 0
                while (cursor.moveToNext()) count++
                count
            }
        }
        sample("entities") { database.beersDao().getAllBeers().first().size }
        sample("stored") { source.observeBeers().first().size }
    }

    private fun measureOfflineSearch(rows: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, BeersDatabase::class.java).build()
        val language = LanguageProvider { "en" }
        val logger = NoOpLogger()
        val localSource = BeersLocalSourceImpl(database)
        val marks = SearchMarks()
        val storage = object : BeersStorage by localSource {
            override fun observeMatchingBeers(
                matches: (name: String, breweryName: String, styleName: String) -> Boolean,
            ) = localSource.observeMatchingBeers(matches).onEach {
                marks.stored = System.nanoTime()
            }
        }
        val repository = repository(storage, language, logger)
        try {
            runBlocking {
                val expected = (1..QUERY_RESULT_COUNT).map { "cached-$it" }.toSet()
                val seed = (1..rows).map { id ->
                    val beer = cachedBeer(id)
                    if (beer.id in expected) beer.copy(name = "Target $id") else beer
                }
                localSource.cacheBeersForDetail(seed)
                profileReads(database, localSource, rows)
                val unrelated = checkNotNull(repository.getBeerById("cached-$rows"))
                val query = BeersQuery(search = "target")
                val emissions = Channel<List<Beer>>(Channel.RENDEZVOUS)
                val first = Samples()
                val update = Samples()
                val observed = object : BeersRepository by repository {
                    override fun observeMatchingBeers(
                        matches: (name: String, breweryName: String, styleName: String) -> Boolean,
                    ) = repository.observeMatchingBeers(matches).onEach {
                        marks.mapped = System.nanoTime()
                        marks.rows = it.size
                    }
                }
                repeat(WARMUPS + SAMPLE_COUNT) { index ->
                    val warmup = index < WARMUPS
                    first.start()
                    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                        observed.cachedSearch(query).collect { state ->
                            check(state is CommonUiState.Success)
                            emissions.send(state.data.items)
                        }
                    }
                    try {
                        val initial = withTimeout(30_000) { emissions.receive() }
                        first.finish(warmup, marks)
                        check(initial.size == expected.size && initial.map { it.id }.toSet() == expected)
                        val changed = unrelated.copy(isFavorite = index % 2 == 0)
                        update.start()
                        check(repository.updateFavorite(changed) == Either.Right(Unit))
                        val refreshed = withTimeout(30_000) { emissions.receive() }
                        update.finish(warmup, marks)
                        check(initial == refreshed)
                    } finally {
                        collector.cancelAndJoin()
                    }
                }
                first.report(rows, "first")
                update.report(rows, "unrelatedFavorite")
            }
        } finally {
            database.close()
        }
    }

    // Boundaries are measured on the same collector, without another query or subscription.
    private class SearchMarks {
        var stored = 0L
        var mapped = 0L
        var rows = 0
    }

    // ART counts bytes allocated across the process, including Room worker threads.
    private class Samples {
        private var started = 0L
        private var before = 0L
        private val nanos = mutableListOf<Long>()
        private val bytes = mutableListOf<Long>()
        private val storageNanos = mutableListOf<Long>()
        private val mappingNanos = mutableListOf<Long>()
        private val resultNanos = mutableListOf<Long>()
        private val mapped = mutableListOf<Int>()

        fun start() {
            before = allocatedBytes()
            started = System.nanoTime()
        }

        fun finish(warmup: Boolean, marks: SearchMarks) {
            val end = System.nanoTime()
            val allocated = allocatedBytes() - before
            check(marks.rows == QUERY_RESULT_COUNT) { "Mapped ${marks.rows} rows for $QUERY_RESULT_COUNT matches" }
            check(marks.stored in started..marks.mapped && marks.mapped <= end)
            if (!warmup) {
                storageNanos += marks.stored - started
                mappingNanos += marks.mapped - marks.stored
                resultNanos += end - marks.mapped
                nanos += end - started
                bytes += allocated
                mapped += marks.rows
            }
        }

        fun report(rows: Int, phase: String) {
            val ordered = nanos.sorted()
            val median = SAMPLE_COUNT / 2 - 1
            val p90 = SAMPLE_COUNT * 9 / 10 - 1
            Log.i(
                TAG,
                "offline rows=$rows phase=$phase samples=${ordered.size} " +
                    "mappedRows=${mapped.distinct()} p50Ns=${ordered[median]} " +
                    "p90Ns=${ordered[p90]} p50Bytes=${bytes.sorted()[median]} " +
                    "toStorageP50Ns=${storageNanos.sorted()[median]} " +
                    "mappingP50Ns=${mappingNanos.sorted()[median]} " +
                    "filterAndDeliveryP50Ns=${resultNanos.sorted()[median]}",
            )
        }

        private fun allocatedBytes() = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
    }

    private fun repository(
        localSource: BeersStorage,
        language: LanguageProvider,
        logger: NoOpLogger,
    ) =
        BeersRepositoryImpl(
            beersRemoteSource = QueryRemoteSource(),
            beersStorage = localSource,
            beersMapper = BeersMapper(language, logger),
            languageProvider = language,
            logger = logger,
        )

    private fun cachedBeer(id: Int) =
        StoredBeer(
            id = "cached-$id",
            name = "Cached beer $id",
            tagline = "",
            description = "",
            imageUrl = "",
            abv = 5.0,
            ibu = 20.0,
            foodPairing = emptyList(),
        )

    private class QueryRemoteSource : BeersRemoteSource {
        override suspend fun getListOfBeers(
            page: Int,
            search: String?,
            typologyId: String?,
            breweryId: String?,
            languageCode: String?,
        ) =
            if (page == 1) {
                BeersPage(
                    items = (1..QUERY_RESULT_COUNT).map { id ->
                        BeersApiResponseItem(id = "query-$id", name = "Query beer $id")
                    },
                    totalCount = QUERY_RESULT_COUNT,
                )
            } else {
                BeersPage(items = emptyList(), totalCount = QUERY_RESULT_COUNT)
            }

        override suspend fun getTypologies() = emptyList<com.simtop.billionbeers.network.models.TypologyApiResponseItem>()

        override suspend fun getBreweries() = emptyList<com.simtop.billionbeers.network.models.BreweryApiResponseItem>()
    }

    private companion object {
        const val TAG = "QueryFlagBenchmark"
        const val WARMUPS = 2
        const val SAMPLE_COUNT = 20
        const val QUERY_RESULT_COUNT = 25
    }
}
