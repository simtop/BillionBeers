package com.simtop.billionbeers.storage.api

data class StoredFavoriteBeerPreview(
  val id: String,
  val name: String,
  val imageUrl: String,
  val availability: Boolean,
)
