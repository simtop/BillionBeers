package com.simtop.billionbeers.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import coil3.compose.AsyncImage
import com.simtop.billionbeers.domain.models.Beer
import com.simtop.billionbeers.shared.app.SharedAppHost
import com.simtop.billionbeers.shared.app.SharedAppShell
import com.simtop.billionbeers.shared.app.catalogRowLabels
import com.simtop.billionbeers.shared.app.loadErrorText
import com.simtop.billionbeers.shared.app.missingImageText
import com.simtop.billionbeers.shared.app.retryText
import com.simtop.billionbeers.shared.beerdetail.MAX_BEER_METRIC_FRACTION_DIGITS
import com.simtop.billionbeers.shared.designsystem.controls.BrandAvailabilityBadge
import com.simtop.billionbeers.shared.designsystem.controls.BrandButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandCard
import com.simtop.billionbeers.shared.designsystem.controls.BrandIcon
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import com.simtop.billionbeers.shared.presentation.OnboardingController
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
    backIcon = { contentDescription ->
      BrandIcon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = contentDescription)
    },
    favoriteIcon = { isFavorite, contentDescription ->
      BrandIcon(
        if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
        contentDescription = contentDescription,
      )
    },
    catalogNavigationIcon = { contentDescription ->
      BrandIcon(Icons.Filled.Home, contentDescription = contentDescription)
    },
    favoritesNavigationIcon = { contentDescription ->
      BrandIcon(Icons.Filled.Favorite, contentDescription = contentDescription)
    },
    savedFiltersNavigationIcon = { contentDescription ->
      BrandIcon(Icons.Filled.Bookmark, contentDescription = contentDescription)
    },
    imageContent = { imageUrl, contentDescription, modifier ->
      if (imageUrl.isNullOrBlank()) {
        Box(modifier, contentAlignment = Alignment.Center) { BrandText(missingImageText()) }
      } else {
        AsyncImage(
          model = imageUrl,
          contentDescription = contentDescription,
          contentScale = ContentScale.Crop,
          modifier = modifier,
        )
      }
    },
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
  val spacing = BillionBeersTheme.spacing
  val inset = spacing.small + spacing.extraSmall
  val artwork = BillionBeersTheme.brand.beerArtworkSize
  BrandCard(
    onClick = onClick,
    modifier =
      Modifier.fillMaxWidth().padding(horizontal = inset, vertical = spacing.extraSmall).semantics {
        role = Role.Button
      },
    containerColor = BillionBeersTheme.colorScheme.surface,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(inset),
      horizontalArrangement = Arrangement.spacedBy(inset),
    ) {
      if (beer.imageUrl.isBlank()) {
        Box(
          modifier = Modifier.width(artwork.width).height(artwork.height),
          contentAlignment = Alignment.Center,
        ) {
          BrandText(missingImageText(), style = BillionBeersTheme.typography.labelSmall)
        }
      } else {
        AsyncImage(
          model = beer.imageUrl,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.width(artwork.width).height(artwork.height),
        )
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(spacing.extraSmall),
      ) {
        BrandText(beer.name, style = BillionBeersTheme.brand.beerTitle)
        if (beer.tagline.isNotBlank()) {
          BrandText(beer.tagline, style = BillionBeersTheme.typography.bodyMedium)
        }
        val classification = listOf(beer.styleName, beer.breweryName).filter(String::isNotBlank)
        if (classification.isNotEmpty()) {
          BrandText(
            classification.joinToString(" · "),
            style = BillionBeersTheme.typography.labelMedium,
            color = BillionBeersTheme.colorScheme.onSurfaceVariant,
          )
        }
        val labels =
          catalogRowLabels(
            formatDesktopMetric(beer.abv),
            formatDesktopMetric(beer.ibu),
            beer.availability,
          )
        BrandText(
          "${labels.abv} · ${labels.ibu}",
          style = BillionBeersTheme.typography.labelMedium,
          color = BillionBeersTheme.colorScheme.onSurfaceVariant,
        )
        BrandAvailabilityBadge(
          text = labels.availability,
          available = beer.availability,
        )
      }
    }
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
