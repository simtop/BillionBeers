package com.simtop.billionbeers.iosshared

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import com.simtop.navigation.contract.DeepLinkParser
import com.simtop.navigation.contract.PortableRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class IosDeepLinkAdapterTest {

  @Test
  fun validStringLinkResolvesCachedBeer() = runTest {
    val beer = Beer.empty.copy(id = "42", name = "Cached IPA")
    val fake = FakeBeersRepository(listOf(beer))
    val lookups = mutableListOf<String>()

    assertEquals(
      PortableRoute.BeerDetail("42"),
      resolveIosDeepLink(
        "${DeepLinkParser.SCHEME}://${DeepLinkParser.HOST_BEERS}/42",
        recordingRepository(fake, lookups),
      ),
    )
    assertEquals(listOf("42"), lookups)
    assertEquals(emptyList(), fake.apiRequests)
  }

  @Test
  fun malformedStringLinkIsRejectedBeforeRepositoryAccess() = runTest {
    val fake = FakeBeersRepository()
    val lookups = mutableListOf<String>()

    assertNull(resolveIosDeepLink("billionbeers://[invalid", recordingRepository(fake, lookups)))
    assertEquals(emptyList(), lookups)
    assertEquals(emptyList(), fake.apiRequests)
  }

  @Test
  fun missingCachedBeerDoesNotFallBackToNetwork() = runTest {
    val fake = FakeBeersRepository(listOf(Beer.empty.copy(id = "other")))
    val lookups = mutableListOf<String>()

    assertNull(
      resolveIosDeepLink(
        "${DeepLinkParser.SCHEME}://${DeepLinkParser.HOST_BEERS}/42",
        recordingRepository(fake, lookups),
      )
    )
    assertEquals(listOf("42"), lookups)
    assertEquals(emptyList(), fake.apiRequests)
  }

  @Test
  fun cancelledCacheLookupPropagatesCancellation() = runTest {
    val cancellation = CancellationException("Host disposed")
    val repository =
      object : BeersRepository by FakeBeersRepository() {
        override suspend fun getBeerById(id: String): Beer? = throw cancellation
      }

    val result = runCatching {
      resolveIosDeepLink(
        "${DeepLinkParser.SCHEME}://${DeepLinkParser.HOST_BEERS}/42",
        repository,
      )
    }

    assertEquals(cancellation, result.exceptionOrNull())
  }

  private fun recordingRepository(
    fake: FakeBeersRepository,
    lookups: MutableList<String>,
  ): BeersRepository =
    object : BeersRepository by fake {
      override suspend fun getBeerById(id: String): Beer? {
        lookups += id
        return fake.getBeerById(id)
      }
    }
}
