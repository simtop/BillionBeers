package com.simtop.billionbeers.iosshared

import com.simtop.navigation.contract.PortableRoute
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Calls to deliver and the publication callback run on the owning main dispatcher. */
internal class IosDeepLinkDelivery(
  private val scope: CoroutineScope,
  private val ioDispatcher: CoroutineDispatcher,
  private val resolve: suspend (String) -> PortableRoute?,
  private val publish: (PortableRoute) -> Unit,
) {
  private var active: Job? = null

  fun deliver(url: String) {
    active?.cancel()
    active = scope.launch {
      val route = withContext(ioDispatcher) { resolve(url) }
      if (route != null) publish(route)
    }
  }
}
