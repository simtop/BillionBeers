package com.simtop.billionbeers.domain.models

/** Fields needed to display a compact favorite beer. */
data class FavoriteBeerPreview(
  val id: String,
  val name: String,
  val imageUrl: String,
  val availability: Boolean,
)
