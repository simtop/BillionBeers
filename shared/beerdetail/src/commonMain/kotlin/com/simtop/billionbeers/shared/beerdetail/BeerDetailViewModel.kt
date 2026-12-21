package com.simtop.billionbeers.shared.beerdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simtop.billionbeers.domain.errors.UpdateAvailabilityError
import com.simtop.billionbeers.domain.errors.UpdateFavoriteError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeerLocalFlags
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.Either
import com.simtop.core.core.retryWithErrorState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

open class BeerDetailViewModel(
  private val beersRepository: BeersRepository,
  private val beerId: String,
  initialBeer: Beer? = null,
) : ViewModel() {

  constructor(
    beersRepository: BeersRepository,
    initialBeer: Beer,
  ) : this(beersRepository, initialBeer.id, initialBeer)

  private var lastKnownBeer = initialBeer
  private var lastCommittedBeer = initialBeer

  private val _beerDetailViewState =
    MutableStateFlow<CommonUiState<Beer>>(
      initialBeer?.let { CommonUiState.Success(it) } ?: CommonUiState.Loading
    )
  val beerDetailViewState: StateFlow<CommonUiState<Beer>> = _beerDetailViewState.asStateFlow()

  private val _events = Channel<BeerDetailEvent>(Channel.BUFFERED)
  val events: Flow<BeerDetailEvent> = _events.receiveAsFlow()

  private val availabilityUpdateMutex = Mutex()
  private val favoriteUpdateMutex = Mutex()
  private var availabilityUpdateVersion = 0L
  private var favoriteUpdateVersion = 0L
  private var loadJob: Job? = null

  init {
    if (initialBeer == null) retryLoad() else observeLocalFlags()
  }

  fun retryLoad() {
    if (loadJob?.isActive == true || _beerDetailViewState.value is CommonUiState.Success) return
    loadJob = viewModelScope.launch {
      _beerDetailViewState.value = CommonUiState.Loading
      try {
        val beer = beersRepository.getBeerById(beerId)
        if (beer == null) {
          _beerDetailViewState.value = CommonUiState.Error()
        } else {
          lastCommittedBeer = beer
          setBeer(beer)
          observeLocalFlags()
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (_: Exception) {
        _beerDetailViewState.value = CommonUiState.Error()
      }
    }
  }

  private fun observeLocalFlags() {
    viewModelScope.launch {
      _beerDetailViewState.subscriptionCount
        .map { it > 0 }
        .distinctUntilChanged()
        .collectLatest { visible ->
          if (!visible) return@collectLatest
          beersRepository
            .observeLocalFlags(setOf(beerId))
            .map { flags -> flags.firstOrNull { it.id == beerId } }
            .retryWithErrorState { null }
            .collect { flags -> flags?.let(::applyLocalFlags) }
        }
    }
  }

  private fun applyLocalFlags(flags: BeerLocalFlags) {
    val current = currentBeer
    // Refresh the rollback values even when a pending edit owns the displayed field.
    lastCommittedBeer =
      current.copy(availability = flags.availability, isFavorite = flags.isFavorite)
    val updated =
      current.copy(
        availability =
          if (availabilityUpdateMutex.isLocked) current.availability else flags.availability,
        isFavorite = if (favoriteUpdateMutex.isLocked) current.isFavorite else flags.isFavorite,
      )
    if (updated != current) setBeer(updated)
  }

  fun updateAvailability() {
    viewModelScope.launch {
      val version = ++availabilityUpdateVersion
      availabilityUpdateMutex.withLock {
        val current = currentBeer
        val newAvailability = !current.availability
        val updated = current.copy(availability = newAvailability)
        setBeer(updated)
        treatResponse(
          result = beersRepository.updateAvailability(updated),
          optimisticAvailability = newAvailability,
          version = version,
        )
      }
    }
  }

  fun updateFavorite() {
    viewModelScope.launch {
      val version = ++favoriteUpdateVersion
      favoriteUpdateMutex.withLock {
        val current = currentBeer
        val newFavorite = !current.isFavorite
        val updated = current.copy(isFavorite = newFavorite)
        setBeer(updated)
        treatFavoriteResponse(
          result = beersRepository.updateFavorite(updated),
          optimisticFavorite = newFavorite,
          version = version,
        )
      }
    }
  }

  protected fun restoreBeer(beer: Beer) {
    lastCommittedBeer = beer
    if (beer != currentBeer) setBeer(beer)
  }

  private val currentBeer: Beer
    get() =
      when (val state = _beerDetailViewState.value) {
        is CommonUiState.Success -> state.data
        else -> checkNotNull(lastKnownBeer) { "Beer $beerId has not loaded" }
      }

  private fun setBeer(beer: Beer) {
    lastKnownBeer = beer
    persistBeer(beer)
    _beerDetailViewState.value = CommonUiState.Success(beer)
  }

  protected open fun persistBeer(beer: Beer) = Unit

  private suspend fun treatFavoriteResponse(
    result: Either<UpdateFavoriteError, Unit>,
    optimisticFavorite: Boolean,
    version: Long,
  ) {
    when (result) {
      is Either.Left -> {
        if (version == favoriteUpdateVersion && currentBeer.isFavorite == optimisticFavorite) {
          setBeer(currentBeer.copy(isFavorite = checkNotNull(lastCommittedBeer).isFavorite))
        }
        _events.send(BeerDetailEvent.ShowError(BeerDetailError.FavoriteUpdate))
      }
      is Either.Right -> {
        lastCommittedBeer = checkNotNull(lastCommittedBeer).copy(isFavorite = optimisticFavorite)
        _events.send(BeerDetailEvent.FavoriteUpdated)
      }
    }
  }

  private suspend fun treatResponse(
    result: Either<UpdateAvailabilityError, Unit>,
    optimisticAvailability: Boolean,
    version: Long,
  ) {
    when (result) {
      is Either.Left -> {
        if (
          version == availabilityUpdateVersion && currentBeer.availability == optimisticAvailability
        ) {
          setBeer(currentBeer.copy(availability = checkNotNull(lastCommittedBeer).availability))
        }
        _events.send(BeerDetailEvent.ShowError(BeerDetailError.AvailabilityUpdate))
      }
      is Either.Right -> {
        lastCommittedBeer =
          checkNotNull(lastCommittedBeer).copy(availability = optimisticAvailability)
      }
    }
  }
}

enum class BeerDetailError {
  FavoriteUpdate,
  AvailabilityUpdate,
}

sealed interface BeerDetailEvent {
  data class ShowError(val error: BeerDetailError) : BeerDetailEvent

  data object FavoriteUpdated : BeerDetailEvent
}
