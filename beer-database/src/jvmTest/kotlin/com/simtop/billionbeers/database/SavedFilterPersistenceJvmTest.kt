package com.simtop.billionbeers.database

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.simtop.billionbeers.database.localsources.BeersLocalSourceImpl
import com.simtop.billionbeers.storage.api.FilterPresetCapacityReachedException
import com.simtop.billionbeers.storage.api.MAX_STORED_FILTER_PRESETS
import com.simtop.billionbeers.storage.api.StoredFilterPreset
import com.simtop.core.core.SystemEpochTimeProvider
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SavedFilterPersistenceJvmTest {
  private val directory = createTempDirectory("saved-filter-persistence").toFile()
  private val file = File(directory, "presets.db").absolutePath
  private var db = openDatabase()
  private val initial = StoredFilterPreset("initial", "IPAs", "ipa", "style-1", null, 1L)
  private val added = StoredFilterPreset("added", "Lagers", "lager", null, "brewery-1", 11L)

  @Test
  fun saveAfterConcurrentRenameKeepsBothPresets() = runBlocking {
    val storage = BeersLocalSourceImpl(db, SystemEpochTimeProvider())
    storage.saveFilterPreset(initial)
    storage.renameFilterPreset(initial.id, "Renamed", 2L)

    storage.saveFilterPreset(initial.copy(id = "new-candidate", updatedAt = 3L))

    val presets = storage.observeSavedFilterPresets().first()
    assertEquals(
      setOf(initial.id to "Renamed", "new-candidate" to initial.name),
      presets.map { it.id to it.name }.toSet(),
    )
    assertReopenedPresets(presets)
  }

  @After
  fun tearDown() {
    db.close()
    directory.deleteRecursively()
  }

  @Test
  fun capacityRejectionPreservesDurableRowsAndAllowsUpdateAndRetry() = runBlocking {
    val storage = BeersLocalSourceImpl(db, SystemEpochTimeProvider())
    val presets =
      (0 until MAX_STORED_FILTER_PRESETS).map { index ->
        initial.copy(id = "preset-$index", name = "Preset $index", updatedAt = index.toLong())
      }
    presets.forEach { storage.saveFilterPreset(it) }
    val before = storage.observeSavedFilterPresets().first()

    try {
      storage.saveFilterPreset(added)
      fail("an additional preset should be rejected at capacity")
    } catch (_: FilterPresetCapacityReachedException) {
      assertEquals(before, storage.observeSavedFilterPresets().first())
    }
    assertReopenedPresets(before)

    val updated = presets.first().copy(name = "Updated", updatedAt = 20L)
    storage.saveFilterPreset(updated)
    storage.deleteFilterPreset(presets.last().id)
    storage.saveFilterPreset(added)
    val expected =
      (presets.drop(1).dropLast(1) + updated + added).sortedByDescending { it.updatedAt }
    assertEquals(expected, storage.observeSavedFilterPresets().first())
    assertEquals(expected, reopenStorage().observeSavedFilterPresets().first())
  }

  @Test
  fun concurrentLogicalPresetSavesCoalesceAtomically() = runBlocking {
    val storage = BeersLocalSourceImpl(db, SystemEpochTimeProvider())
    val first = initial.copy(id = "candidate-1", updatedAt = 2L)
    val second = initial.copy(id = "candidate-2", updatedAt = 3L)

    coroutineScope {
      listOf(first, second)
        .map { preset -> async { storage.saveFilterPreset(preset) } }
        .forEach { it.await() }
    }

    val saved = storage.observeSavedFilterPresets().first()
    assertEquals(1, saved.size)
    assertTrue(saved.single().id in setOf("candidate-1", "candidate-2"))
    assertTrue(saved.single().updatedAt in setOf(2L, 3L))
  }

  @Test
  fun abortedSavePreservesDurableRowsAndAllowsRetry() = runBlocking {
    assertAbortRecovery("INSERT", listOf(added, initial)) { it.saveFilterPreset(added) }
  }

  @Test
  fun abortedRenamePreservesDurableRowsAndAllowsRetry() = runBlocking {
    assertAbortRecovery("UPDATE", listOf(initial.copy(name = "Renamed", updatedAt = 3L))) {
      it.renameFilterPreset(initial.id, "Renamed", 3L)
    }
  }

  @Test
  fun abortedDeletePreservesDurableRowsAndAllowsRetry() = runBlocking {
    assertAbortRecovery("DELETE", emptyList()) { it.deleteFilterPreset(initial.id) }
  }

  private suspend fun assertAbortRecovery(
    operation: String,
    expected: List<StoredFilterPreset>,
    mutate: suspend (BeersLocalSourceImpl) -> Unit,
  ) {
    val storage = BeersLocalSourceImpl(db, SystemEpochTimeProvider())
    storage.saveFilterPreset(initial)
    // Abort after the statement changes the row, exercising SQLite rollback rather than a fake.
    executeSql(
      "CREATE TRIGGER fail_preset_mutation AFTER $operation ON filter_presets " +
        "BEGIN SELECT RAISE(ABORT, 'preset mutation failure'); END"
    )
    val failure = runCatching { mutate(storage) }.exceptionOrNull()
    assertTrue(
      "the trigger should reject the write: $failure",
      failure?.message.orEmpty().contains("preset mutation failure"),
    )
    assertEquals(listOf(initial), storage.observeSavedFilterPresets().first())

    assertReopenedPresets(listOf(initial))
    executeSql("DROP TRIGGER fail_preset_mutation")
    mutate(storage)
    assertEquals(expected, storage.observeSavedFilterPresets().first())
    assertEquals(expected, reopenStorage().observeSavedFilterPresets().first())
  }

  private suspend fun executeSql(sql: String) {
    db.useConnection(false) { connection ->
      connection.usePrepared(sql) { it.step() }
    }
  }

  private suspend fun assertReopenedPresets(expected: List<StoredFilterPreset>) {
    val reopened = openDatabase()
    try {
      assertEquals(
        expected,
        BeersLocalSourceImpl(reopened, SystemEpochTimeProvider())
          .observeSavedFilterPresets()
          .first(),
      )
    } finally {
      reopened.close()
    }
  }

  private fun reopenStorage(): BeersLocalSourceImpl {
    db.close()
    db = openDatabase()
    return BeersLocalSourceImpl(db, SystemEpochTimeProvider())
  }

  private fun openDatabase(): BeersDatabase =
    Room.databaseBuilder(file) { BeersDatabaseConstructor.initialize() }
      .setDriver(BundledSQLiteDriver())
      .build()
}
