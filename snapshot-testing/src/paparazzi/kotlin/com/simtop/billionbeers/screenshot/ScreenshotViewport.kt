package com.simtop.billionbeers.screenshot

import android.content.res.Configuration
import android.util.DisplayMetrics
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import com.android.resources.ScreenOrientation
import com.simtop.billionbeers.snapshot.testing.PreviewConfiguration
import java.io.File
import kotlin.math.roundToInt

private val PreviewConfiguration.exactViewport: Boolean
  get() = previewGroup == "Exact viewport"

internal fun DeviceConfig.withPreviewViewport(request: PreviewConfiguration): DeviceConfig {
  if (!request.exactViewport) return this
  require(request.widthDp > 0 && request.heightDp > 0) {
    "Exact viewport requires positive widthDp and heightDp"
  }
  val scale = density.dpiValue.toFloat() / DisplayMetrics.DENSITY_DEFAULT
  return copy(
    screenWidth = (request.widthDp * scale).roundToInt(),
    screenHeight = (request.heightDp * scale).roundToInt(),
    orientation =
      if (request.widthDp > request.heightDp) ScreenOrientation.LANDSCAPE
      else ScreenOrientation.PORTRAIT,
  )
}

/** Check the incoming root before content can override its own composition locals. */
@Composable
internal fun ScreenshotViewport(request: PreviewConfiguration, content: @Composable () -> Unit) {
  val focused = System.getProperty("billionbeers.screenshot.focus") != null
  if (!focused && !request.exactViewport) {
    content()
    return
  }
  BoxWithConstraints(propagateMinConstraints = true) {
    if (request.exactViewport) {
      val density = LocalDensity.current
      val width = with(density) { request.widthDp.dp.roundToPx() }
      val height = with(density) { request.heightDp.dp.roundToPx() }
      check(constraints.maxWidth == width && constraints.maxHeight == height) {
        "Expected an exact ${width}x${height} px viewport, got $constraints"
      }
    }
    if (focused) WriteFocusedViewport(request, constraints)
    content()
  }
}

@Composable
private fun WriteFocusedViewport(request: PreviewConfiguration, root: Constraints) {
  val output = checkNotNull(System.getProperty("billionbeers.screenshot.inventory"))
  val density = LocalDensity.current
  val config = LocalConfiguration.current
  val direction = LocalLayoutDirection.current
  val dark = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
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
            if (request.exactViewport) "exact" else "preset",
          )
          .joinToString("\t")
      )
  }
}
