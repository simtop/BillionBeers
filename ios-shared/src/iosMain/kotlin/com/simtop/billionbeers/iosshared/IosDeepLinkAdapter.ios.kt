package com.simtop.billionbeers.iosshared

import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.navigation.contract.PortableRoute
import platform.Foundation.NSURL

internal suspend fun resolveIosDeepLink(
  urlString: String,
  repository: BeersRepository,
): PortableRoute? {
  val url = NSURL.URLWithString(urlString) ?: return null
  val pathSegments =
    url.pathComponents
      ?.mapNotNull { component -> component as? String }
      ?.filter { it != "/" }
      .orEmpty()
  return resolveIosDeepLink(url.scheme, url.host, pathSegments, repository)
}
