package com.simtop.billionbeers.iosshared

import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.core.core.runSuspendCatching
import com.simtop.navigation.contract.DeepLinkParser
import com.simtop.navigation.contract.PortableRoute

internal suspend fun resolveIosDeepLink(
  scheme: String?,
  host: String?,
  pathSegments: List<String>,
  repository: BeersRepository,
): PortableRoute? {
  val route = DeepLinkParser.parse(scheme, host, pathSegments) ?: return null
  return when (route) {
    is PortableRoute.BeerDetail ->
      runSuspendCatching { repository.getBeerById(route.beerId) }
        .fold(
          onSuccess = { beer -> beer?.let { route } },
          onFailure = { route },
        )
    else -> route
  }
}
