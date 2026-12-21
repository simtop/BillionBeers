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
): Flow<CommonUiState<PagedListUiModel<Beer>>> = observeMatchingBeers { name, brewery, style ->
  val term = query.search.orEmpty()
  (query.styleId == null || style.equals(styleName, ignoreCase = true)) &&
    (name.contains(term, ignoreCase = true) ||
      brewery.contains(term, ignoreCase = true) ||
      style.contains(term, ignoreCase = true))
}
  .map<List<Beer>, CommonUiState<PagedListUiModel<Beer>>> { matches ->
    CommonUiState.Success(PagedListUiModel(items = matches))
  }
  .retryWithErrorState { CommonUiState.Error(errorKey = CommonUiErrorKey.FailedToLoadBeers) }

fun String.searchTermOrNull(): String? = trim().takeIf { it.length >= MIN_QUERY_LENGTH }

private const val MIN_QUERY_LENGTH = 2
