package com.simtop.billionbeers.shared.presentation

import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.core.core.CommonUiErrorKey
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.PagedListUiModel
import com.simtop.core.core.retryWithErrorState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Include detail-only records without changing catalog membership or remote paging keys. */
fun BeersRepository.cachedSearch(
  query: BeersQuery,
  styleName: String? = null,
): Flow<CommonUiState<PagedListUiModel<Beer>>> =
  observeBeers()
    .map<List<Beer>, CommonUiState<PagedListUiModel<Beer>>> { beers ->
      val term = query.search.orEmpty()
      val matches = beers.filter { beer ->
        (query.styleId == null || beer.styleName.equals(styleName, ignoreCase = true)) &&
          (beer.name.contains(term, ignoreCase = true) ||
            beer.breweryName.contains(term, ignoreCase = true) ||
            beer.styleName.contains(term, ignoreCase = true))
      }
      CommonUiState.Success(PagedListUiModel(items = matches))
    }
    .retryWithErrorState { CommonUiState.Error(errorKey = CommonUiErrorKey.FailedToLoadBeers) }

fun String.searchTermOrNull(): String? = trim().takeIf { it.length >= MIN_QUERY_LENGTH }

private const val MIN_QUERY_LENGTH = 2
