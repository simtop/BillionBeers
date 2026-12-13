package com.simtop.billionbeers.di

import com.simtop.core.core.NetworkStatus
import com.simtop.core.di.NetworkingModule
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.flow.flowOf

@BindingContainer
@ContributesTo(AppScope::class, replaces = [NetworkingModule::class])
object FakeNetworkingModule {
  // The fake pager supplies search results even when the emulator has no validated network.
  @Provides fun networkStatus(): NetworkStatus = NetworkStatus { flowOf(true) }
}
