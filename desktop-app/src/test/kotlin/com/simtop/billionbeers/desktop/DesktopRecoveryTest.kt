package com.simtop.billionbeers.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import com.simtop.billionbeers.shared.designsystem.controls.BrandSurface
import com.simtop.billionbeers.shared.designsystem.theme.BillionBeersTheme
import com.simtop.core.core.CommonUiErrorKey
import com.simtop.core.core.CommonUiState
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DesktopRecoveryTest {
  private val original = Locale.getDefault()

  @After
  fun restoreLocale() {
    Locale.setDefault(original)
  }

  @Test
  fun emptyCatalogIsNotALoadFailure() =
    checkRecovery("en", CommonUiErrorKey.NoBeersFound to "No beers found", "Retry")

  @Test
  fun offlineMessageUsesTheHostLanguage() =
    checkRecovery("es", CommonUiErrorKey.NoInternet to "Sin conexión a internet", "Reintentar")

  @Test
  fun rateLimitExplainsWhenToRetry() =
    checkRecovery(
      "fr",
      CommonUiErrorKey.RateLimited to "Trop de requêtes. Veuillez patienter un instant.",
      "Réessayer",
      dark = true,
      scale = 2f,
    )

  @Test
  fun shortPaneStillAllowsRetryAtDoubleTextSize() {
    Locale.setDefault(Locale.ENGLISH)
    runSkikoComposeUiTest(size = Size(320f, 136f), density = Density(1f, 2f)) {
      var retries = 0
      setContent {
        BillionBeersTheme(darkTheme = false) {
          desktopHost.errorContent(CommonUiState.Error(errorKey = CommonUiErrorKey.RateLimited)) {
            retries++
          }
        }
      }
      onNodeWithText("Retry").performScrollTo().assertIsDisplayed().performClick()
      runOnIdle { assertEquals(1, retries) }
    }
  }

  private fun checkRecovery(
    language: String,
    expected: Pair<CommonUiErrorKey, String>,
    retry: String,
    dark: Boolean = false,
    scale: Float = 1f,
  ) {
    val (key, message) = expected
    Locale.setDefault(Locale.forLanguageTag(language))
    runSkikoComposeUiTest(size = Size(390f, 420f), density = Density(1f, scale)) {
      var retries = 0
      setContent {
        BillionBeersTheme(darkTheme = dark) {
          BrandSurface(
            modifier = Modifier.fillMaxSize(),
            color = BillionBeersTheme.colors.background,
          ) {
            desktopHost.errorContent(CommonUiState.Error(errorKey = key)) { retries++ }
          }
        }
      }
      val file = File("build/qa/recovery-$language.png")
      file.parentFile.mkdirs()
      ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
      onNodeWithText(message)
        .assertIsDisplayed()
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
      onNodeWithText(retry).assertIsDisplayed().performClick()
      runOnIdle { assertEquals(1, retries) }
    }
  }
}
