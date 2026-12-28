package com.simtop.billionbeers.shared.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import billionbeers.shared.app.generated.resources.Res
import billionbeers.shared.app.generated.resources.beer_placeholder
import com.simtop.billionbeers.shared.designsystem.controls.BrandText
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import org.jetbrains.compose.resources.painterResource

/** Decorative row tiles cannot fit translated copy at large font scales. */
@Composable
fun BeerImagePlaceholder(description: String?, modifier: Modifier) {
  if (description == null) {
    Image(
      painter = painterResource(Res.drawable.beer_placeholder),
      contentDescription = null,
      modifier = modifier.background(BillionBeersTheme.brand.imagePlaceholder),
    )
  } else {
    Box(
      modifier.semantics { contentDescription = description },
      contentAlignment = Alignment.Center,
    ) {
      BrandText(missingImageText(), style = BillionBeersTheme.typography.labelSmall)
    }
  }
}
