package com.simtop.billionbeers.shared.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import billionbeers.shared.app.generated.resources.Res
import billionbeers.shared.app.generated.resources.all_styles
import billionbeers.shared.app.generated.resources.back
import billionbeers.shared.app.generated.resources.browse
import billionbeers.shared.app.generated.resources.catalog
import billionbeers.shared.app.generated.resources.clear_filters
import billionbeers.shared.app.generated.resources.clear_style
import billionbeers.shared.app.generated.resources.end_list
import billionbeers.shared.app.generated.resources.end_results
import billionbeers.shared.app.generated.resources.favorites
import billionbeers.shared.app.generated.resources.favorites_empty
import billionbeers.shared.app.generated.resources.filter_name
import billionbeers.shared.app.generated.resources.filter_preset_limit_reached
import billionbeers.shared.app.generated.resources.load_error
import billionbeers.shared.app.generated.resources.load_more_failed
import billionbeers.shared.app.generated.resources.mutate_filter_failed
import billionbeers.shared.app.generated.resources.no_results
import billionbeers.shared.app.generated.resources.result_count
import billionbeers.shared.app.generated.resources.retry
import billionbeers.shared.app.generated.resources.save_filter
import billionbeers.shared.app.generated.resources.save_filter_failed
import billionbeers.shared.app.generated.resources.saved_filters
import billionbeers.shared.app.generated.resources.search
import billionbeers.shared.app.generated.resources.search_hint
import billionbeers.shared.app.generated.resources.search_prompt
import billionbeers.shared.app.generated.resources.style_filter
import com.simtop.billionbeers.domain.errors.MutateFilterPresetError
import com.simtop.billionbeers.domain.errors.SaveFilterPresetError
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.domain.models.BeersQuery
import com.simtop.billionbeers.domain.models.SavedFilterPreset
import com.simtop.billionbeers.domain.repositories.BeerCatalogMetadataRepository
import com.simtop.billionbeers.domain.repositories.BeersPagerFactory
import com.simtop.billionbeers.domain.repositories.BeersRepository
import com.simtop.billionbeers.domain.repositories.SavedFilterPresetsRepository
import com.simtop.billionbeers.domain.usecases.SaveFilterPresetUseCase
import com.simtop.billionbeers.shared.beerbrowse.SharedBrowseBeersContent
import com.simtop.billionbeers.shared.beerbrowse.SharedBrowseHomeContent
import com.simtop.billionbeers.shared.beerdetail.BeerDetailError
import com.simtop.billionbeers.shared.beerdetail.BeerDetailEvent
import com.simtop.billionbeers.shared.beerdetail.SharedBeerDetailContent
import com.simtop.billionbeers.shared.beerdetail.SharedBeerDetailLoadError
import com.simtop.billionbeers.shared.beersearch.BeersSearchStyleFilter
import com.simtop.billionbeers.shared.beersearch.SharedBeersSearchContent
import com.simtop.billionbeers.shared.beersearch.hasSearchCriteria
import com.simtop.billionbeers.shared.beerslist.SharedBeersListContent
import com.simtop.billionbeers.shared.designsystem.components.rememberNavigationLabel
import com.simtop.billionbeers.shared.designsystem.controls.BrandButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandCircularProgressIndicator
import com.simtop.billionbeers.shared.designsystem.controls.BrandIcon
import com.simtop.billionbeers.shared.designsystem.controls.BrandIconButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandNavigationBar
import com.simtop.billionbeers.shared.designsystem.controls.BrandNavigationBarItem
import com.simtop.billionbeers.shared.designsystem.controls.BrandNavigationRail
import com.simtop.billionbeers.shared.designsystem.controls.BrandNavigationRailItem
import com.simtop.billionbeers.shared.designsystem.controls.BrandOutlinedTextField
import com.simtop.billionbeers.shared.designsystem.controls.BrandSurface
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.controls.BrandTextButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandTopAppBar
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import com.simtop.billionbeers.shared.favorites.SharedFavoritesContent
import com.simtop.billionbeers.shared.presentation.FilterPresetFormLabels
import com.simtop.billionbeers.shared.presentation.LocalOnboardingHints
import com.simtop.billionbeers.shared.presentation.OnboardingController
import com.simtop.billionbeers.shared.presentation.OnboardingIntroductions
import com.simtop.billionbeers.shared.presentation.SharedBackIcon
import com.simtop.billionbeers.shared.presentation.SharedErrorView
import com.simtop.billionbeers.shared.presentation.SharedFilterPresetForm
import com.simtop.billionbeers.shared.presentation.SharedIntroductionHint
import com.simtop.billionbeers.shared.presentation.SharedOnboardingHost
import com.simtop.billionbeers.shared.presentation.SharedWelcomeScreen
import com.simtop.billionbeers.shared.presentation.dismissHintText
import com.simtop.billionbeers.shared.presentation.favoriteHintText
import com.simtop.core.core.CommonUiErrorKey
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.CoroutineDispatcherProvider
import com.simtop.core.core.Either
import com.simtop.navigation.contract.PortableRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private data class SharedAppNavigationDestination(
  val route: PortableRoute,
  val label: String,
  val icon: @Composable (String) -> Unit,
)

sealed interface SharedAppNavigationEvent {
  data class Push(val route: PortableRoute, val savedFilter: SavedFilterPreset? = null) :
    SharedAppNavigationEvent

  data class Pop(val route: PortableRoute) : SharedAppNavigationEvent

  data class Replace(val route: PortableRoute) : SharedAppNavigationEvent
}

/** Host restoration commands; saved results remain internal, not a portable public route. */
sealed interface SharedAppNavigationRequest {
  data class Route(val route: PortableRoute) : SharedAppNavigationRequest

  data class SavedFilter(val preset: SavedFilterPreset) : SharedAppNavigationRequest
}

/** Host adapters with shared defaults for actions and localized recovery. */
data class SharedAppHost(
  val beerRow: @Composable (Beer, () -> Unit) -> Unit,
  val errorContent: @Composable (CommonUiState.Error, () -> Unit) -> Unit = { state, retry ->
    SharedErrorView(message = loadErrorText(state), retryLabel = retryText(), onRetry = retry)
  },
  val backIcon: @Composable (String) -> Unit = { SharedBackIcon(it) },
  val favoriteIcon: @Composable (Boolean, String) -> Unit = { favorite, description ->
    BrandIcon(if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, description)
  },
  val catalogNavigationIcon: @Composable (String) -> Unit = { BrandIcon(Icons.Filled.Home, it) },
  val favoritesNavigationIcon: @Composable (String) -> Unit = {
    BrandIcon(Icons.Filled.Favorite, it)
  },
  val savedFiltersNavigationIcon: @Composable (String) -> Unit = {
    BrandIcon(Icons.AutoMirrored.Filled.List, it)
  },
  val imageContent: @Composable (String, String?, Modifier) -> Unit,
  val onboarding: OnboardingController? = null,
  val formatMetric: (Double) -> String = { it.toString() },
  val bypassWelcome: Boolean = false,
  val detailAnimationsDisabled: Boolean = false,
  val detailTitleTextStyle: @Composable () -> TextStyle? = { null },
  val darkTheme: Boolean = false,
  val routeRequests: Flow<PortableRoute> = emptyFlow(),
  val navigationRequests: Flow<SharedAppNavigationRequest> = emptyFlow(),
  val onNavigationEvent: (SharedAppNavigationEvent) -> Unit = {},
  val messageContent: @Composable (String) -> Unit = { message ->
    BrandSurface(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
      BrandText(text = message, modifier = Modifier.padding(16.dp))
    }
  },
)

@Composable
fun SharedAppShell(
  repository: BeersRepository,
  catalogMetadataRepository: BeerCatalogMetadataRepository,
  savedFilterPresetsRepository: SavedFilterPresetsRepository,
  pagerFactory: BeersPagerFactory,
  coroutineDispatcher: CoroutineDispatcherProvider,
  host: SharedAppHost,
  modifier: Modifier = Modifier,
  initialRoute: PortableRoute = PortableRoute.BeersList,
  onClose: () -> Unit = {},
) {
  BillionBeersTheme(darkTheme = host.darkTheme) {
    val content: @Composable () -> Unit = {
      SharedAppContent(
        repository,
        catalogMetadataRepository,
        savedFilterPresetsRepository,
        pagerFactory,
        coroutineDispatcher,
        host,
        modifier,
        initialRoute,
        onClose,
      )
    }
    val onboarding = host.onboarding
    if (onboarding == null) content()
    else
      SharedOnboardingHost(
        controller = onboarding,
        bypassWelcome = host.bypassWelcome,
        welcome = { onComplete -> SharedWelcomeScreen(onComplete) },
        content = content,
      )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedAppContent(
  repository: BeersRepository,
  catalogMetadataRepository: BeerCatalogMetadataRepository,
  savedFilterPresetsRepository: SavedFilterPresetsRepository,
  pagerFactory: BeersPagerFactory,
  coroutineDispatcher: CoroutineDispatcherProvider,
  host: SharedAppHost,
  modifier: Modifier = Modifier,
  initialRoute: PortableRoute = PortableRoute.BeersList,
  onClose: () -> Unit = {},
) {
  val onNavigationEvent by rememberUpdatedState(host.onNavigationEvent)
  val navigation =
    remember(
      repository,
      catalogMetadataRepository,
      savedFilterPresetsRepository,
      pagerFactory,
      coroutineDispatcher,
    ) {
      SharedAppNavigationState(
        repository,
        catalogMetadataRepository,
        savedFilterPresetsRepository,
        pagerFactory,
        coroutineDispatcher,
        initialRoute,
        onNavigationEvent = { onNavigationEvent(it) },
      )
    }
  DisposableEffect(navigation) { onDispose { navigation.disposeAll() } }
  val coroutineScope = rememberCoroutineScope()
  val saveFilterPreset =
    remember(savedFilterPresetsRepository) {
      SaveFilterPresetUseCase(savedFilterPresetsRepository)
    }

  LaunchedEffect(host.routeRequests, host.navigationRequests) {
    merge(
        host.routeRequests.map { SharedAppNavigationRequest.Route(it) },
        host.navigationRequests,
      )
      .collectLatest { request ->
        when (request) {
          is SharedAppNavigationRequest.Route -> navigation.replaceFromRoute(request.route)
          is SharedAppNavigationRequest.SavedFilter ->
            navigation.replaceFromSavedFilter(request.preset)
        }
      }
  }

  val entry = navigation.current
  val route = entry.route
  val canGoBack = navigation.entries.size > 1 || route is PortableRoute.BeersSearch
  var message by remember(entry) { mutableStateOf<StringResource?>(null) }
  LaunchedEffect(message) {
    if (message != null) {
      delay(4_000L)
      message = null
    }
  }

  fun pop() {
    if (!navigation.pop()) {
      onClose()
    }
  }

  fun navigate(next: PortableRoute) {
    navigation.navigate(next)
  }

  suspend fun savePreset(name: String, query: BeersQuery): Boolean =
    when (val result = saveFilterPreset(name, query)) {
      is Either.Right -> true
      is Either.Left -> {
        when (result.value) {
          SaveFilterPresetError.InvalidName -> Unit
          SaveFilterPresetError.CapacityReached -> message = Res.string.filter_preset_limit_reached
          is SaveFilterPresetError.Unknown -> message = Res.string.save_filter_failed
        }
        false
      }
    }

  fun applyPreset(preset: SavedFilterPreset) {
    navigation.selectSavedFilter(preset)
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val navigationItems =
      listOf(
        SharedAppNavigationDestination(
          route = PortableRoute.BeersList,
          label = stringResource(Res.string.catalog),
          icon = host.catalogNavigationIcon,
        ),
        SharedAppNavigationDestination(
          route = PortableRoute.Favorites,
          label = stringResource(Res.string.favorites),
          icon = host.favoritesNavigationIcon,
        ),
        SharedAppNavigationDestination(
          route = PortableRoute.SavedFilterPresets,
          label = stringResource(Res.string.saved_filters),
          icon = host.savedFiltersNavigationIcon,
        ),
      )
    val navigationRoutes = navigationItems.map { it.route }
    val showNavigation = route in navigationRoutes
    val expandedCatalogDetail = resolveExpandedCatalogDetailPanes(maxWidth, navigation.entries)
    val navigationRoute = expandedCatalogDetail?.catalog?.route ?: route
    val showNavigationRail = shouldShowNavigationRail(maxWidth, navigationRoute, navigationRoutes)
    val navigationLabel = rememberNavigationLabel(navigationItems.map { it.label })
    Scaffold(
      modifier = Modifier.fillMaxSize(),
      topBar = {
        if (shouldShowShellTopBar(entry)) {
          ShellTopBar(
            title =
              when (route) {
                PortableRoute.BeersList -> stringResource(Res.string.catalog)
                PortableRoute.Favorites -> stringResource(Res.string.favorites)
                PortableRoute.BeersSearch -> stringResource(Res.string.search)
                PortableRoute.SavedFilterPresets ->
                  (entry as? SavedFilterResultsEntry)?.preset?.name
                    ?: stringResource(Res.string.saved_filters)
                PortableRoute.BeerBrowse -> stringResource(Res.string.browse)
                is PortableRoute.BeerBrowseSelection -> route.category.name
                is PortableRoute.BeerDetail -> route.beerId
              },
            showBack = canGoBack,
            back = stringResource(Res.string.back),
            backIcon = host.backIcon,
            onBack = ::pop,
          )
        }
      },
      bottomBar = {
        Column {
          message?.let { currentMessage ->
            Box(Modifier.fillMaxWidth().padding(16.dp).testTag("shell_message")) {
              host.messageContent(stringResource(currentMessage))
            }
          }
          if (showNavigation && !showNavigationRail) {
            SharedAppNavigationBar(
              destinations = navigationItems,
              selectedRoute = route,
              navigationLabel = navigationLabel,
              onNavigate = ::navigate,
            )
          }
        }
      },
    ) { padding ->
      Row(modifier = Modifier.fillMaxSize().padding(padding)) {
        if (showNavigationRail) {
          SharedAppNavigationRail(
            destinations = navigationItems,
            selectedRoute = navigationRoute,
            navigationLabel = navigationLabel,
            onNavigate = ::navigate,
          )
        }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
          if (expandedCatalogDetail != null) {
            ExpandedCatalogDetail(
              catalog = expandedCatalogDetail.catalog,
              detail = expandedCatalogDetail.detail,
              host = host,
              onBeerClick = { navigation.selectDetail(it.id) },
              onSearch = { navigate(PortableRoute.BeersSearch) },
              onBrowse = { navigate(PortableRoute.BeerBrowse) },
              onSaveQuery = { name -> savePreset(name, BeersQuery()) },
              onBack = ::pop,
              animationsDisabled = host.detailAnimationsDisabled,
              onMessage = { message = it },
            )
          } else {
            when (entry) {
              is ListEntry ->
                ListDestination(
                  entry = entry,
                  host = host,
                  onBeerClick = { navigate(PortableRoute.BeerDetail(it.id)) },
                  onSearch = { navigate(PortableRoute.BeersSearch) },
                  onBrowse = { navigate(PortableRoute.BeerBrowse) },
                  onSaveQuery = { name -> savePreset(name, BeersQuery()) },
                )
              is FavoritesEntry ->
                FavoritesDestination(
                  entry = entry,
                  host = host,
                  onBeerClick = { navigate(PortableRoute.BeerDetail(it.id)) },
                )
              is SavedFiltersEntry ->
                SavedFiltersDestination(
                  entry = entry,
                  onApply = ::applyPreset,
                  onRename = { preset, name ->
                    when (val result = entry.rename(preset.id, name)) {
                      is Either.Right -> true
                      is Either.Left -> {
                        if (result.value is MutateFilterPresetError.Unknown) {
                          message = Res.string.mutate_filter_failed
                        }
                        false
                      }
                    }
                  },
                  onDelete = { preset ->
                    val succeeded = entry.delete(preset.id) is Either.Right
                    if (!succeeded) message = Res.string.mutate_filter_failed
                    succeeded
                  },
                )
              is SearchEntry ->
                SearchDestination(
                  entry = entry,
                  host = host,
                  onBeerClick = { navigate(PortableRoute.BeerDetail(it.id)) },
                  onSaveQuery = { name ->
                    savePreset(name, entry.viewModel.uiState.value.activeQuery)
                  },
                )
              is BrowseHomeEntry ->
                BrowseHomeDestination(
                  entry = entry,
                  host = host,
                  onSelection = navigation::selectBrowse,
                  onBack = ::pop,
                )
              is BrowseBeersEntry ->
                BrowseBeersDestination(
                  entry = entry,
                  host = host,
                  onBack = ::pop,
                  onBeerClick = { navigate(PortableRoute.BeerDetail(it.id)) },
                  onSaveQuery = { name -> savePreset(name, entry.selection.toQuery()) },
                )
              is SavedFilterResultsEntry ->
                SavedFilterResultsDestination(
                  entry = entry,
                  host = host,
                  onBack = ::pop,
                  onBeerClick = { navigate(PortableRoute.BeerDetail(it.id)) },
                )
              is DetailEntry ->
                DetailDestination(
                  entry = entry,
                  host = host,
                  onBack = ::pop,
                  animationsDisabled = host.detailAnimationsDisabled,
                  onMessage = { message = it },
                )
              is ManagedSharedAppEntry -> error("Unhandled shared app entry: $entry")
            }
          }
        }
      }
    }
  }
}

internal fun shouldShowShellTopBar(entry: SharedAppEntry): Boolean {
  if (entry is SavedFilterResultsEntry) return false
  return entry.route !is PortableRoute.BeerBrowse &&
    entry.route !is PortableRoute.BeerBrowseSelection &&
    entry.route !is PortableRoute.BeerDetail
}

@Composable
private fun SharedAppNavigationBar(
  destinations: List<SharedAppNavigationDestination>,
  selectedRoute: PortableRoute,
  navigationLabel: @Composable (String) -> Unit,
  onNavigate: (PortableRoute) -> Unit,
) {
  BrandNavigationBar {
    destinations.forEach { destination ->
      BrandNavigationBarItem(
        selected = selectedRoute == destination.route,
        onClick = { onNavigate(destination.route) },
        icon = { destination.icon(destination.label) },
        label = { navigationLabel(destination.label) },
      )
    }
  }
}

@Composable
private fun SharedAppNavigationRail(
  destinations: List<SharedAppNavigationDestination>,
  selectedRoute: PortableRoute,
  navigationLabel: @Composable (String) -> Unit,
  onNavigate: (PortableRoute) -> Unit,
) {
  BrandNavigationRail {
    destinations.forEach { destination ->
      BrandNavigationRailItem(
        selected = selectedRoute == destination.route,
        onClick = { onNavigate(destination.route) },
        icon = { destination.icon(destination.label) },
        label = { navigationLabel(destination.label) },
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTopBar(
  title: String,
  showBack: Boolean,
  back: String,
  backIcon: @Composable (String) -> Unit,
  onBack: () -> Unit,
) {
  BrandTopAppBar(
    navigationIcon = {
      if (showBack) {
        BrandIconButton(onClick = onBack) { backIcon(back) }
      }
    },
    title = { BrandText(title) },
  )
}

@Composable
private fun ExpandedCatalogDetail(
  catalog: ListEntry,
  detail: DetailEntry,
  host: SharedAppHost,
  onBeerClick: (Beer) -> Unit,
  onSearch: () -> Unit,
  onBrowse: () -> Unit,
  onSaveQuery: suspend (String) -> Boolean,
  onBack: () -> Unit,
  animationsDisabled: Boolean,
  onMessage: (StringResource) -> Unit,
) {
  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Row(modifier = Modifier.fillMaxWidth().fillMaxHeight().widthIn(max = 1440.dp)) {
      Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) {
        ListDestination(
          entry = catalog,
          host = host,
          onBeerClick = onBeerClick,
          onSearch = onSearch,
          onBrowse = onBrowse,
          onSaveQuery = onSaveQuery,
        )
      }
      Box(
        modifier =
          Modifier.fillMaxHeight()
            .width(1.dp)
            .background(BillionBeersTheme.colorScheme.outlineVariant)
      )
      Box(modifier = Modifier.weight(0.58f).fillMaxHeight()) {
        DetailDestination(
          entry = detail,
          host = host,
          onBack = onBack,
          showBackButton = false,
          animationsDisabled = animationsDisabled,
          onMessage = onMessage,
        )
      }
    }
  }
}

@Composable
private fun ListDestination(
  entry: ListEntry,
  host: SharedAppHost,
  onBeerClick: (Beer) -> Unit,
  onSearch: () -> Unit,
  onBrowse: () -> Unit,
  onSaveQuery: suspend (String) -> Boolean = { false },
) {
  val viewState by entry.viewModel.beerListViewState.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f)) {
      SharedBeersListContent(
        viewState = viewState,
        beerRow = { beer -> host.beerRow(beer) { onBeerClick(beer) } },
        loadingContent = { LoadingContent() },
        emptyContent = { retry ->
          host.errorContent(CommonUiState.Error(errorKey = CommonUiErrorKey.NoBeersFound), retry)
        },
        errorContent = host.errorContent,
        loadMoreFailedText = stringResource(Res.string.load_more_failed),
        retryText = stringResource(Res.string.retry),
        endOfListText =
          ((viewState as? CommonUiState.Success)?.data?.items?.size ?: 0).let {
            pluralStringResource(Res.plurals.end_list, it, it)
          },
        onScrollToBottom = entry.viewModel::onScrollToBottom,
        onRefresh = entry.viewModel::refresh,
        onRetry = entry.viewModel::refresh,
        onRetryLoadMore = entry.viewModel::onRetryLoadMore,
        listState = entry.listState,
      )
    }
    ShellActions(onSearch, onBrowse, onSaveQuery)
  }
}

@Composable
private fun FavoritesDestination(
  entry: FavoritesEntry,
  host: SharedAppHost,
  onBeerClick: (Beer) -> Unit,
) {
  val viewState by entry.viewModel.viewState.collectAsStateWithLifecycle()
  SharedFavoritesContent(
    viewState = viewState,
    emptyText = stringResource(Res.string.favorites_empty),
    errorText = stringResource(Res.string.load_error),
    beerRow = { beer -> host.beerRow(beer) { onBeerClick(beer) } },
    listState = entry.listState,
  )
}

@Composable
private fun SearchDestination(
  entry: SearchEntry,
  host: SharedAppHost,
  onBeerClick: (Beer) -> Unit,
  onSaveQuery: suspend (String) -> Boolean,
) {
  val uiState by entry.viewModel.uiState.collectAsStateWithLifecycle()
  val query = uiState.query
  val styles = uiState.styles
  val selectedStyle = uiState.selectedStyle
  val activeQuery = uiState.activeQuery
  val viewState = uiState.viewState
  val count = (viewState as? CommonUiState.Success)?.data?.items?.size ?: 0
  Column(Modifier.fillMaxSize()) {
    BrandOutlinedTextField(
      value = query,
      onValueChange = entry.viewModel::onQueryChange,
      label = { BrandText(stringResource(Res.string.search_hint)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(12.dp),
    )
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BeersSearchStyleFilter(
        styles = styles,
        selectedStyle = selectedStyle,
        styleLabel = stringResource(Res.string.style_filter),
        allStylesLabel = stringResource(Res.string.all_styles),
        clearStyleLabel = stringResource(Res.string.clear_style),
        retryLabel = stringResource(Res.string.retry),
        onStyleChange = entry.viewModel::onStyleSelected,
        onRetryStyles = entry.viewModel::retryStyles,
      )
      if (activeQuery.hasSearchCriteria()) {
        BrandTextButton(onClick = entry.viewModel::onResetFilters) {
          BrandText(stringResource(Res.string.clear_filters))
        }
      }
    }
    SaveFilterForm(
      onSaveQuery = onSaveQuery,
      modifier = Modifier.padding(horizontal = 12.dp),
      enabled = activeQuery.hasSearchCriteria(),
    )
    Box(Modifier.weight(1f)) {
      SharedBeersSearchContent(
        viewState = viewState,
        query = query,
        beerRow = { beer -> host.beerRow(beer) { onBeerClick(beer) } },
        loadingContent = { LoadingContent() },
        emptyContent = { ShellHint(stringResource(Res.string.search_prompt)) },
        noResultsContent = { ShellHint(stringResource(Res.string.no_results, it)) },
        errorContent = host.errorContent,
        resultCountContent = {
          BrandText(
            pluralStringResource(Res.plurals.result_count, it, it),
            modifier = Modifier.padding(12.dp),
          )
        },
        loadMoreFailedText = stringResource(Res.string.load_more_failed),
        retryText = stringResource(Res.string.retry),
        endOfListText = pluralStringResource(Res.plurals.end_results, count, count),
        onScrollToBottom = entry.viewModel::onScrollToBottom,
        onRetryLoadMore = entry.viewModel::onRetryLoadMore,
        onRetrySearch = entry.viewModel::onRetrySearch,
        contentPadding = PaddingValues(),
        listState = entry.listState,
      )
    }
  }
}

@Composable
private fun BrowseHomeDestination(
  entry: BrowseHomeEntry,
  host: SharedAppHost,
  onSelection: (BrowseSelection) -> Unit,
  onBack: () -> Unit,
) {
  val styles by entry.viewModel.styles.collectAsStateWithLifecycle()
  val breweries by entry.viewModel.breweries.collectAsStateWithLifecycle()
  SharedBrowseHomeContent(
    strings = browseStrings(),
    styles = styles,
    breweries = breweries,
    selectedTab = entry.selectedTab,
    onTabSelected = {
      entry.selectedTab = it
      if (it == 1) entry.viewModel.onBreweriesTabSelected()
    },
    onStyleClick = { onSelection(BrowseSelection(styleId = it.id, name = it.name)) },
    onBreweryClick = { onSelection(BrowseSelection(breweryId = it.id, name = it.name)) },
    onBack = onBack,
    backIcon = host.backIcon,
    onRetryStyles = entry.viewModel::retryStyles,
    onRetryBreweries = entry.viewModel::retryBreweries,
    errorContent = host.errorContent,
  )
}

@Composable
private fun BrowseBeersDestination(
  entry: BrowseBeersEntry,
  host: SharedAppHost,
  onBack: () -> Unit,
  onBeerClick: (Beer) -> Unit,
  onSaveQuery: suspend (String) -> Boolean,
) {
  val viewState by entry.viewModel.viewState.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxSize()) {
    SaveFilterForm(
      onSaveQuery = onSaveQuery,
      modifier = Modifier.padding(horizontal = 12.dp),
    )
    Box(Modifier.weight(1f)) {
      SharedBrowseBeersContent(
        strings = browseStrings(),
        title = entry.selection.name,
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
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailDestination(
  entry: DetailEntry,
  host: SharedAppHost,
  onBack: () -> Unit,
  showBackButton: Boolean = true,
  animationsDisabled: Boolean,
  onMessage: (StringResource) -> Unit,
) {
  val state by entry.viewModel.beerDetailViewState.collectAsStateWithLifecycle()
  LaunchedEffect(entry.viewModel) { entry.viewModel.observeLocalFlags() }
  val hints = LocalOnboardingHints.current
  var hintChecked by remember(entry) { mutableStateOf(false) }
  var hintVisible by remember(entry) { mutableStateOf(false) }
  LaunchedEffect(entry, state, hints) {
    val current = state
    if (current is CommonUiState.Success && !hintChecked && hints != null) {
      hintChecked = true
      if (!current.data.isFavorite) hintVisible = hints.claim(OnboardingIntroductions.favorites)
    }
  }
  LaunchedEffect(entry.viewModel) {
    entry.viewModel.events.collectLatest { event ->
      if (event == BeerDetailEvent.FavoriteUpdated) hintVisible = false
      if (event is BeerDetailEvent.ShowError) {
        onMessage(
          when (event.error) {
            BeerDetailError.FavoriteUpdate,
            BeerDetailError.AvailabilityUpdate -> Res.string.load_error
          }
        )
      }
    }
  }
  when (val currentState = state) {
    CommonUiState.Loading,
    CommonUiState.Empty -> LoadingContent()
    is CommonUiState.Error ->
      SharedBeerDetailLoadError(
        onBackClick = onBack,
        backIcon = { host.backIcon(stringResource(Res.string.back)) },
        errorContent = { host.errorContent(currentState, entry.viewModel::retryLoad) },
        showBackButton = showBackButton,
      )
    is CommonUiState.Success ->
      SharedBeerDetailContent(
        beer = currentState.data,
        strings = detailStrings(host.formatMetric),
        onBackClick = onBack,
        onToggleAvailability = entry.viewModel::updateAvailability,
        onToggleFavorite = entry.viewModel::updateFavorite,
        backIcon = host.backIcon,
        favoriteIcon = host.favoriteIcon,
        imageContent = host.imageContent,
        animationsDisabled = animationsDisabled,
        titleTextStyle = host.detailTitleTextStyle(),
        showBackButton = showBackButton,
        favoriteHint = {
          if (hintVisible && hints != null)
            SharedIntroductionHint(
              text = favoriteHintText(),
              dismissLabel = dismissHintText(),
              onDismiss = { hintVisible = false },
            )
        },
      )
  }
}

@Composable
private fun ShellActions(
  onSearch: () -> Unit,
  onBrowse: () -> Unit,
  onSaveQuery: suspend (String) -> Boolean,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    Row(Modifier.fillMaxWidth()) {
      BrandButton(onClick = onSearch, modifier = Modifier.weight(1f)) {
        BrandText(stringResource(Res.string.search))
      }
      BrandButton(onClick = onBrowse, modifier = Modifier.weight(1f).padding(start = 8.dp)) {
        BrandText(stringResource(Res.string.browse))
      }
    }
    SaveFilterForm(onSaveQuery, modifier = Modifier.padding(top = 8.dp))
  }
}

@Composable
private fun SaveFilterForm(
  onSaveQuery: suspend (String) -> Boolean,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  var name by remember { mutableStateOf("") }
  val scope = rememberCoroutineScope()
  SharedFilterPresetForm(
    name = name,
    onNameChange = { name = it },
    onSave = {
      scope.launch {
        if (onSaveQuery(name)) name = ""
      }
    },
    labels =
      FilterPresetFormLabels(
        stringResource(Res.string.filter_name),
        stringResource(Res.string.save_filter),
      ),
    modifier = modifier,
    enabled = enabled,
  )
}

@Composable
private fun LoadingContent() {
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    BrandCircularProgressIndicator()
  }
}

@Composable
private fun ShellHint(text: String) {
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    BrandText(text, style = BillionBeersTheme.typography.bodyLarge)
  }
}
