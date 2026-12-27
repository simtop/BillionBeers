package com.simtop.billionbeers.devfavorites.di

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.testing.domain.FakeBeersRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@ContributesTo(AppScope::class)
interface DevFakesModule {
  @Provides
  @SingleIn(AppScope::class)
  fun provideBeersRepository(): BeersRepository = FakeBeersRepository(initialBeers = favorites)
}

private val favorites =
  listOf(
    Beer(
      id = "1",
      name = "Harbor Pale",
      tagline = "Citrus and pine",
      description = "A crisp pale ale.",
      imageUrl = "",
      abv = 4.5,
      ibu = 35.0,
      foodPairing = listOf("Fish and chips"),
      isFavorite = true,
    ),
    Beer(
      id = "2",
      name = "Night Porter",
      tagline = "Roasted malt",
      description = "A dark porter with notes of cocoa.",
      imageUrl = "",
      abv = 5.2,
      ibu = 28.0,
      foodPairing = listOf("Chocolate cake"),
      isFavorite = true,
    ),
  )
