package com.simtop.billionbeers.presentation

import androidx.lifecycle.ViewModel
import com.simtop.billionbeers.domain.errors.SaveFilterPresetError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.domain.repositories.SavedFilterPresetsRepository
import com.simtop.billionbeers.domain.usecases.SaveFilterPresetUseCase
import com.simtop.core.core.Either
import com.simtop.core.core.runSuspendCatching
import com.simtop.navigation.AndroidNavigationContribution
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey

@ContributesIntoMap(AppScope::class)
@ViewModelKey(AppNavigationViewModel::class)
@Inject
class AppNavigationViewModel(
  private val beersRepository: BeersRepository,
  savedFilterPresetsRepository: SavedFilterPresetsRepository,
  val navigationContributions: Set<AndroidNavigationContribution> = emptySet(),
) : ViewModel() {
  private val saveFilterPreset = SaveFilterPresetUseCase(savedFilterPresetsRepository)

  // Resolves a deep-linked beer id against the local cache - portable routes only carry the id.
  suspend fun resolveBeer(beerId: String): Beer? = beersRepository.getBeerById(beerId)

  suspend fun canOpenBeerLink(beerId: String): Boolean = runSuspendCatching {
    resolveBeer(beerId)
  }
    .fold(
      onSuccess = { it != null },
      onFailure = { true },
    )

  suspend fun savePreset(
    name: String,
    query: BeersQuery,
  ): Either<SaveFilterPresetError, Unit> = saveFilterPreset(name, query)
}
