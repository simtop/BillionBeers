package com.simtop.billionbeers.iosshared

import com.simtop.navigation.contract.PortableRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class IosDeepLinkDeliveryTest {
  @Test
  fun newerLinkWinsEvenWhenOlderLookupDoesNotCooperateWithCancellation() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val releaseLookup = CompletableDeferred<Unit>()
    val published = mutableListOf<PortableRoute>()
    val delivery =
      IosDeepLinkDelivery(
        this,
        dispatcher,
        { url ->
          if (url == "detail") {
            withContext(NonCancellable) { releaseLookup.await() }
            PortableRoute.BeerDetail("42")
          } else {
            PortableRoute.Favorites
          }
        },
        published::add,
      )

    delivery.deliver("detail")
    runCurrent()
    delivery.deliver("favorites")
    runCurrent()
    releaseLookup.complete(Unit)
    runCurrent()

    assertEquals(listOf<PortableRoute>(PortableRoute.Favorites), published)
  }
}
