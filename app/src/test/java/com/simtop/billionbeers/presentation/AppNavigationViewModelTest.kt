package com.simtop.billionbeers.presentation

import com.simtop.billionbeers.domain.errors.SaveFilterPresetError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.testing.MainDispatcherExtension
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.billionbeers.testing.domain.FakeSavedFilterPresetsRepository
import com.simtop.core.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import strikt.api.expectThat
import strikt.assertions.isEqualTo
import strikt.assertions.isTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppNavigationViewModelTest {

  @JvmField @Rule val mainDispatcher = MainDispatcherExtension()
  private val testDispatcher
    get() = mainDispatcher.testDispatcher

  @Test
  fun `detail link opens for read errors but propagates cancellation`() =
    runTest(testDispatcher) {
      var failure: Exception = IllegalStateException("read failed")
      val repository =
        object : BeersRepository by FakeBeersRepository() {
          override suspend fun getBeerById(id: String): Beer? = throw failure
        }
      val viewModel = AppNavigationViewModel(repository, FakeSavedFilterPresetsRepository())

      expectThat(viewModel.canOpenBeerLink("42")).isEqualTo(true)
      failure = CancellationException("cancelled")
      val result = runCatching { viewModel.canOpenBeerLink("42") }
      expectThat(result.exceptionOrNull() is CancellationException).isEqualTo(true)
    }

  @Test
  fun `cached deep link beer resolves from local repository`() =
    runTest(testDispatcher) {
      val cachedBeer = Beer.empty.copy(id = "42", name = "Cached")
      val repository = FakeBeersRepository(listOf(cachedBeer))
      val viewModel = AppNavigationViewModel(repository, FakeSavedFilterPresetsRepository())

      expectThat(viewModel.resolveBeer("42")).isEqualTo(cachedBeer)
    }

  @Test
  fun `uncached deep link beer does not trigger remote lookup`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val viewModel = AppNavigationViewModel(repository, FakeSavedFilterPresetsRepository())

      expectThat(viewModel.resolveBeer("42")).isEqualTo(null)
    }

  @Test
  fun `saved preset trims its name and retains the complete query`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val savedFilters = FakeSavedFilterPresetsRepository()
      val viewModel = AppNavigationViewModel(repository, savedFilters)
      val query = BeersQuery(search = "ipa", styleId = "style-1", breweryId = "brewery-1")

      viewModel.savePreset("  My IPA\n", query)
      testScheduler.runCurrent()

      val saved = savedFilters.observeSavedFilterPresets().first().single()
      expectThat(saved.name).isEqualTo("My IPA")
      expectThat(saved.query).isEqualTo(query)
      expectThat(saved.id.isNotBlank()).isTrue()
    }

  @Test
  fun `blank and overlong names do not save a preset`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val savedFilters = FakeSavedFilterPresetsRepository()
      val viewModel = AppNavigationViewModel(repository, savedFilters)

      listOf("", " \t\n", "x".repeat(SavedFilterPreset.MAX_NAME_LENGTH + 1)).forEach { name ->
        expectThat(viewModel.savePreset(name, BeersQuery()))
          .isEqualTo(Either.Left(SaveFilterPresetError.InvalidName))
      }
      testScheduler.runCurrent()

      expectThat(savedFilters.observeSavedFilterPresets().first()).isEqualTo(emptyList())
    }

  @Test
  fun `maximum length is checked after trimming`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val savedFilters = FakeSavedFilterPresetsRepository()
      val name = "x".repeat(SavedFilterPreset.MAX_NAME_LENGTH)

      AppNavigationViewModel(repository, savedFilters).savePreset(" $name ", BeersQuery())
      testScheduler.runCurrent()

      expectThat(savedFilters.observeSavedFilterPresets().first().single().name).isEqualTo(name)
    }

  @Test
  fun `saving the same normalized name and query updates rather than duplicates the preset`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val savedFilters = FakeSavedFilterPresetsRepository()
      val viewModel = AppNavigationViewModel(repository, savedFilters)
      val query = BeersQuery(search = "ipa")

      viewModel.savePreset("IPA", query)
      testScheduler.runCurrent()
      val original = savedFilters.observeSavedFilterPresets().first().single()
      viewModel.savePreset(" IPA ", query)
      testScheduler.runCurrent()

      val saved = savedFilters.observeSavedFilterPresets().first().single()
      expectThat(saved.id).isEqualTo(original.id)
      expectThat(saved.query).isEqualTo(query)
      expectThat(saved.name).isEqualTo("IPA")
    }

  @Test
  fun `presets with the same name retain different queries`() =
    runTest(testDispatcher) {
      val repository = FakeBeersRepository()
      val savedFilters = FakeSavedFilterPresetsRepository()
      val viewModel = AppNavigationViewModel(repository, savedFilters)
      val queries = listOf(BeersQuery(styleId = "style-1"), BeersQuery(breweryId = "brewery-1"))

      queries.forEach { viewModel.savePreset("IPA", it) }
      testScheduler.runCurrent()

      expectThat(savedFilters.observeSavedFilterPresets().first().map { it.query }.toSet())
        .isEqualTo(queries.toSet())
    }
}
