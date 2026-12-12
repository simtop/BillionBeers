package com.simtop.billionbeers.shared.app

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simtop.navigation.contract.PortableRoute

internal enum class SharedAppWidthClass {
  Compact,
  Medium,
  Expanded,
}

internal fun classifySharedAppWidth(width: Dp): SharedAppWidthClass =
  when {
    width < 600.dp -> SharedAppWidthClass.Compact
    width < 840.dp -> SharedAppWidthClass.Medium
    else -> SharedAppWidthClass.Expanded
  }

internal fun shouldShowNavigationRail(width: Dp, route: PortableRoute): Boolean =
  classifySharedAppWidth(width) == SharedAppWidthClass.Expanded &&
    (route == PortableRoute.BeersList ||
      route == PortableRoute.Favorites ||
      route == PortableRoute.SavedFilterPresets)

internal data class ExpandedCatalogDetailPanes(val catalog: ListEntry, val detail: DetailEntry)

internal fun resolveExpandedCatalogDetailPanes(
  width: Dp,
  entries: List<SharedAppEntry>,
): ExpandedCatalogDetailPanes? {
  val catalog = entries.firstOrNull() as? ListEntry
  val detail = entries.lastOrNull() as? DetailEntry
  val onlyDetailsFollowCatalog = entries.drop(1).all { it is DetailEntry }

  return if (
    classifySharedAppWidth(width) == SharedAppWidthClass.Expanded && onlyDetailsFollowCatalog
  ) {
    catalog?.let { catalogPane ->
      detail?.let { detailPane ->
        ExpandedCatalogDetailPanes(catalog = catalogPane, detail = detailPane)
      }
    }
  } else {
    null
  }
}
