package com.simtop.feature.beerslist

import androidx.lifecycle.ViewModel
import com.simtop.billionbeers.domain.repositories.BeersPagerFactory
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.shared.beerslist.BeersListViewModel as SharedBeersListViewModel
import com.simtop.core.core.CoroutineDispatcherProvider
import com.simtop.core.core.NetworkStatus
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey(BeersListViewModel::class)
@Inject
class BeersListViewModel(
  beersRepository: BeersRepository,
  beersPagerFactory: BeersPagerFactory,
  networkStatus: NetworkStatus,
  dispatchers: CoroutineDispatcherProvider,
) : SharedBeersListViewModel(beersRepository, beersPagerFactory, dispatchers, networkStatus)

typealias BeersListEvent = com.simtop.billionbeers.shared.beerslist.BeersListEvent
