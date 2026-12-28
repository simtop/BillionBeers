package com.simtop.billionbeers.presentation.android.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.core.designsystem.component.PreviewLightDark
import com.simtop.billionbeers.core.designsystem.theme.BillionBeersTheme
import com.simtop.billionbeers.presentation.android.R
import com.simtop.billionbeers.shared.designsystem.controls.BrandIcon
import com.simtop.billionbeers.shared.presentation.SharedErrorView
import io.github.simtop.vitrine.VitrineComponent

@Composable
fun ComposeEmptyCatalogView(onRetry: () -> Unit, modifier: Modifier = Modifier) {
  SharedErrorView(
    message = stringResource(R.string.browse_no_beers),
    retryLabel = stringResource(R.string.retry),
    modifier = modifier,
    onRetry = onRetry,
  )
}

@VitrineComponent(tab = "Utilities")
@Composable
fun ComposeErrorView(
  modifier: Modifier = Modifier,
  message: String = stringResource(R.string.empty_state),
  onRetry: () -> Unit = {},
) {
  SharedErrorView(
    message = message,
    retryLabel = stringResource(R.string.retry),
    modifier = modifier,
    onRetry = onRetry,
    leadingContent = {
      BrandIcon(
        imageVector = Icons.Default.Warning,
        contentDescription = null,
        modifier = Modifier.size(64.dp),
        tint = BillionBeersTheme.colorScheme.error,
      )
    },
  )
}

@PreviewLightDark
@Composable
internal fun ComposeErrorViewPreview() {
  BillionBeersTheme { ComposeErrorView() }
}
