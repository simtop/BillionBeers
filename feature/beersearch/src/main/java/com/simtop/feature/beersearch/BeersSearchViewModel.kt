package com.simtop.feature.beersearch

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.simtop.billionbeers.domain.repositories.BeerCatalogMetadataRepository
import com.simtop.billionbeers.domain.repositories.BeersPagerFactory
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.shared.beersearch.BeersSearchEvent as SharedBeersSearchEvent
import com.simtop.billionbeers.shared.beersearch.BeersSearchViewModel as SharedBeersSearchViewModel
import com.simtop.billionbeers.shared.beersearch.SearchInput
import com.simtop.core.core.CoroutineDispatcherProvider
import com.simtop.core.core.NetworkStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

@AssistedInject
class BeersSearchViewModel(
  coroutineDispatcher: CoroutineDispatcherProvider,
  beersPagerFactory: BeersPagerFactory,
  networkStatus: NetworkStatus,
  repository: BeersRepository,
  catalogMetadataRepository: BeerCatalogMetadataRepository,
  @Assisted private val savedStateHandle: SavedStateHandle,
) :
  SharedBeersSearchViewModel(
    coroutineDispatcher = coroutineDispatcher,
    beersPagerFactory = beersPagerFactory,
    catalogMetadataRepository = catalogMetadataRepository,
    networkStatus = networkStatus,
    repository = repository,
    initial =
      SearchInput(
        query = savedStateHandle.get<String>(KEY_QUERY).orEmpty(),
        styleId = savedStateHandle[KEY_STYLE_ID],
        styleName = savedStateHandle[KEY_STYLE_NAME],
      ),
  ) {

  @AssistedFactory
  @ViewModelAssistedFactoryKey(BeersSearchViewModel::class)
  @ContributesIntoMap(AppScope::class)
  fun interface Factory : ViewModelAssistedFactory {
    override fun create(extras: CreationExtras): BeersSearchViewModel =
      create(extras.createSavedStateHandle())

    fun create(@Assisted savedStateHandle: SavedStateHandle): BeersSearchViewModel
  }

  init {
    uiState
      .onEach { state ->
        savedStateHandle[KEY_QUERY] = state.query
        savedStateHandle[KEY_STYLE_ID] = state.selectedStyleId
        savedStateHandle[KEY_STYLE_NAME] =
          state.selectedStyle?.takeIf { it.id == state.selectedStyleId }?.name
      }
      .launchIn(viewModelScope)
  }

  private companion object {
    const val KEY_QUERY = "search_query"
    const val KEY_STYLE_NAME = "search_style_name"
    const val KEY_STYLE_ID = "search_style_id"
  }
}

typealias BeersSearchEvent = SharedBeersSearchEvent
