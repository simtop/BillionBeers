package com.simtop.billionbeers.screenshot

import android.content.res.Configuration
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.simtop.billionbeers.snapshot.testing.PreviewConfiguration
import java.io.File

/** Observe the focused root before content can override its own composition locals. */
@Composable
internal fun ScreenshotViewport(request: PreviewConfiguration, content: @Composable () -> Unit) {
  if (System.getProperty("billionbeers.screenshot.focus") == null) {
    content()
    return
  }
  val output = checkNotNull(System.getProperty("billionbeers.screenshot.inventory"))
  BoxWithConstraints(propagateMinConstraints = true) {
    val root = constraints
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val direction = LocalLayoutDirection.current
    val dark =
      (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    SideEffect {
      File(output, "viewport.tsv")
        .writeText(
          listOf(
              request.widthDp,
              request.heightDp,
              root.minWidth,
              root.maxWidth,
              root.minHeight,
              root.maxHeight,
              density.density,
              density.fontScale,
              if (dark) "dark" else "light",
              config.locales[0].toLanguageTag(),
              direction.name.lowercase(),
            )
            .joinToString("\t")
        )
    }
    content()
  }
}
