package com.simtop.feature.beersearch

import androidx.lifecycle.SavedStateHandle
import com.simtop.billionbeers.testing.MainDispatcherExtension
import com.simtop.billionbeers.testing.domain.FakeBeersPagerFactory
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.core.core.NetworkStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import strikt.api.expectThat
import strikt.assertions.isEqualTo

@OptIn(ExperimentalCoroutinesApi::class)
class BeersSearchViewModelAdapterTest {

  @JvmField @RegisterExtension val mainDispatcher = MainDispatcherExtension()

  @Test
  fun `restored query is exposed and query changes are saved`() =
    runTest(mainDispatcher.testDispatcher) {
      val repository = FakeBeersRepository()
      val savedStateHandle = SavedStateHandle(mapOf("search_query" to "ipa"))
      val viewModel =
        BeersSearchViewModel(
          coroutineDispatcher = mainDispatcher.dispatcherProvider,
          beersPagerFactory = FakeBeersPagerFactory(repository),
          catalogMetadataRepository = repository,
          repository = repository,
          networkStatus = NetworkStatus { flowOf(true) },
          savedStateHandle = savedStateHandle,
        )

      expectThat(viewModel.uiState.value.query).isEqualTo("ipa")

      viewModel.onQueryChange("stout")
      runCurrent()

      expectThat(savedStateHandle.get<String>("search_query")).isEqualTo("stout")
    }

  @Test
  fun `restored style is exposed and style changes are saved`() =
    runTest(mainDispatcher.testDispatcher) {
      val repository = FakeBeersRepository()
      val savedStateHandle = SavedStateHandle(mapOf("search_style_id" to "style-1"))
      val viewModel =
        BeersSearchViewModel(
          coroutineDispatcher = mainDispatcher.dispatcherProvider,
          beersPagerFactory = FakeBeersPagerFactory(repository),
          catalogMetadataRepository = repository,
          repository = repository,
          networkStatus = NetworkStatus { flowOf(true) },
          savedStateHandle = savedStateHandle,
        )

      expectThat(viewModel.uiState.value.selectedStyleId).isEqualTo("style-1")

      viewModel.onStyleSelected("style-2")
      runCurrent()

      expectThat(savedStateHandle.get<String>("search_style_id")).isEqualTo("style-2")
    }
}
