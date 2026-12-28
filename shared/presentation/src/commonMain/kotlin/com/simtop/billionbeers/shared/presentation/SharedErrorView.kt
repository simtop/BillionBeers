package com.simtop.billionbeers.shared.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.simtop.billionbeers.shared.designsystem.controls.BrandButton
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme

/** Announces the message and keeps Retry reachable when large text exceeds the available pane. */
@Composable
fun SharedErrorView(
  message: String,
  retryLabel: String,
  modifier: Modifier = Modifier,
  onRetry: () -> Unit = {},
  leadingContent: (@Composable () -> Unit)? = null,
) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(BillionBeersTheme.spacing.large),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    if (leadingContent != null) {
      leadingContent()
      Spacer(modifier = Modifier.height(BillionBeersTheme.spacing.medium))
    }

    BrandText(
      text = message,
      style = BillionBeersTheme.typography.bodyLarge,
      textAlign = TextAlign.Center,
      color = BillionBeersTheme.colorScheme.onSurface,
      modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )

    Spacer(modifier = Modifier.height(BillionBeersTheme.spacing.large))

    BrandButton(onClick = onRetry) { BrandText(text = retryLabel) }
  }
}
