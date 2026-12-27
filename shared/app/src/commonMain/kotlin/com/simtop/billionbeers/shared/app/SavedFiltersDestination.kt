package com.simtop.billionbeers.shared.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import billionbeers.shared.app.generated.resources.Res
import billionbeers.shared.app.generated.resources.delete
import billionbeers.shared.app.generated.resources.filter_name
import billionbeers.shared.app.generated.resources.filters_empty
import billionbeers.shared.app.generated.resources.load_failed
import billionbeers.shared.app.generated.resources.rename
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.shared.savedfilters.SharedSavedFiltersContent
import com.simtop.core.core.CommonUiState
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SavedFiltersDestination(
  entry: SavedFiltersEntry,
  onApply: (SavedFilterPreset) -> Unit,
  onRename: suspend (SavedFilterPreset, String) -> Boolean,
  onDelete: suspend (SavedFilterPreset) -> Boolean,
) {
  val viewState by entry.presets.collectAsStateWithLifecycle(CommonUiState.Loading)
  SharedSavedFiltersContent(
    viewState = viewState,
    strings =
      com.simtop.billionbeers.shared.savedfilters.SavedFiltersStrings(
        empty = stringResource(Res.string.filters_empty),
        loadFailed = stringResource(Res.string.load_failed),
        name = stringResource(Res.string.filter_name),
        rename = stringResource(Res.string.rename),
        delete = stringResource(Res.string.delete),
      ),
    onApply = onApply,
    onRename = onRename,
    onDelete = onDelete,
    modifier = Modifier,
  )
}

@Composable
internal fun SavedFilterResultsDestination(
  entry: SavedFilterResultsEntry,
  host: SharedAppHost,
  onBack: () -> Unit,
  onBeerClick: (com.simtop.billionbeers.domain.models.Beer) -> Unit,
) {
  val viewState by entry.viewModel.viewState.collectAsStateWithLifecycle()
  com.simtop.billionbeers.shared.beerbrowse.SharedBrowseBeersContent(
    strings = browseStrings(),
    title = entry.preset.name,
    viewState = viewState,
    onBack = onBack,
    backIcon = host.backIcon,
    onBeerClick = onBeerClick,
    onScrollToBottom = entry.viewModel::onScrollToBottom,
    onRetryLoadMore = entry.viewModel::onRetryLoadMore,
    onRetryFirstPage = entry.viewModel::onRetryFirstPage,
    errorContent = host.errorContent,
    beerRow = { beer, onClick -> host.beerRow(beer, onClick) },
    listState = entry.listState,
  )
}
