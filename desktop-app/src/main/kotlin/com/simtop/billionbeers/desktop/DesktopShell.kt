package com.simtop.billionbeers.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import coil3.compose.AsyncImage
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.shared.app.BeerImagePlaceholder
import com.simtop.billionbeers.shared.app.SharedAppHost
import com.simtop.billionbeers.shared.app.SharedAppShell
import com.simtop.billionbeers.shared.app.catalogRowLabels
import com.simtop.billionbeers.shared.app.loadErrorText
import com.simtop.billionbeers.shared.app.retryText
import com.simtop.billionbeers.shared.beerdetail.MAX_BEER_METRIC_FRACTION_DIGITS
import com.simtop.billionbeers.shared.designsystem.controls.BrandButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import com.simtop.billionbeers.shared.presentation.OnboardingController
import com.simtop.billionbeers.shared.presentation.SharedBeerListItem
import com.simtop.core.core.CommonUiState
import com.simtop.core.core.DefaultCoroutineDispatcherProvider
import java.io.File
import java.text.NumberFormat

@Composable
fun DesktopShell(runtime: DesktopDataRuntime, onboardingFile: File) {
  val scope = rememberCoroutineScope()
  val onboarding =
    remember(runtime, onboardingFile) {
      OnboardingController(DesktopOnboardingStore(onboardingFile), scope)
    }
  // The pager-factory binding is unscoped, and the dispatcher is created here. Keep both stable
  // for this runtime so an incidental host recomposition preserves SharedAppShell navigation.
  val pagerFactory = remember(runtime) { runtime.pagerFactory }
  val coroutineDispatcher = remember(runtime) { DefaultCoroutineDispatcherProvider() }
  val lifecycleOwner =
    rememberLifecycleOwner(
      parent = null,
      maxLifecycle =
        if (LocalWindowInfo.current.isWindowFocused) Lifecycle.State.RESUMED
        else Lifecycle.State.CREATED,
    )
  CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
    SharedAppShell(
      repository = runtime.repository,
      catalogMetadataRepository = runtime.catalogMetadataRepository,
      savedFilterPresetsRepository = runtime.savedFilterPresetsRepository,
      pagerFactory = pagerFactory,
      coroutineDispatcher = coroutineDispatcher,
      host = desktopHost.copy(onboarding = onboarding),
    )
  }
}

internal val desktopHost =
  SharedAppHost(
    formatMetric = ::formatDesktopMetric,
    beerRow = { beer, onClick -> DesktopBeerRow(beer, onClick) },
    errorContent = { state, retry -> DesktopError(state, retry) },
    imageContent = { url, description, modifier -> DesktopBeerImage(url, description, modifier) },
    detailAnimationsDisabled = false,
  )

private fun formatDesktopMetric(value: Double): String =
  NumberFormat.getNumberInstance()
    .apply {
      minimumFractionDigits = 0
      maximumFractionDigits = MAX_BEER_METRIC_FRACTION_DIGITS
    }
    .format(value)

@Composable
private fun DesktopBeerRow(beer: Beer, onClick: () -> Unit) {
  SharedBeerListItem(
    beer = beer,
    labels =
      catalogRowLabels(
        formatDesktopMetric(beer.abv),
        formatDesktopMetric(beer.ibu),
        beer.availability,
      ),
    onClick = onClick,
    imageContent = { modifier ->
      DesktopBeerImage(beer.imageUrl, null, modifier)
    },
    titleMaxLines = Int.MAX_VALUE,
    taglineMaxLines = Int.MAX_VALUE,
    classification =
      listOf(beer.styleName, beer.breweryName).filter(String::isNotBlank).joinToString(" · "),
  )
}

@Composable
private fun DesktopBeerImage(
  url: String?,
  description: String?,
  modifier: Modifier,
) {
  if (url.isNullOrBlank()) {
    BeerImagePlaceholder(description, modifier)
  } else {
    AsyncImage(
      model = url,
      contentDescription = description,
      contentScale = ContentScale.Crop,
      modifier = modifier,
    )
  }
}

@Composable
private fun DesktopError(state: CommonUiState.Error, retry: () -> Unit) {
  Box(
    Modifier.fillMaxWidth().padding(BillionBeersTheme.spacing.large),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement =
        Arrangement.spacedBy(
          BillionBeersTheme.spacing.small + BillionBeersTheme.spacing.extraSmall
        ),
    ) {
      BrandText(
        state.message ?: loadErrorText(),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
      )
      BrandButton(onClick = retry) { BrandText(retryText()) }
    }
  }
}
