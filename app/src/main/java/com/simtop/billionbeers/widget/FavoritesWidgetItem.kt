package com.simtop.billionbeers.widget

import com.simtop.billionbeers.domain.models.Beer

internal const val FAVORITES_WIDGET_LIMIT = 3

data class FavoritesWidgetItem(
  val id: String,
  val name: String,
  val imageUrl: String,
  val availability: Boolean,
)

fun List<Beer>.toFavoritesWidgetItems(
  maxItems: Int = FAVORITES_WIDGET_LIMIT
): List<FavoritesWidgetItem> =
  asSequence()
    .take(maxItems)
    .map {
      FavoritesWidgetItem(
        id = it.id,
        name = it.name,
        imageUrl = it.imageUrl,
        availability = it.availability,
      )
    }
    .toList()
