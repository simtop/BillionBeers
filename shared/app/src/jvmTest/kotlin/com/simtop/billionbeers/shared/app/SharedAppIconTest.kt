package com.simtop.billionbeers.shared.app

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SharedAppIconTest {
  @Test
  fun favoritesChangeFillAndSavedFiltersMirrorWithoutGlyphText() =
    runSkikoComposeUiTest(size = Size(144f, 24f), density = Density(1f, 2f)) {
      val host =
        SharedAppHost(
          beerRow = { _, _ -> },
          errorContent = { _, _ -> },
          imageContent = { _, _, _ -> },
        )
      setContent {
        Surface(color = Color.White, contentColor = Color.Black) {
          Row {
            host.catalogNavigationIcon("Catalog")
            host.favoritesNavigationIcon("Favorites")
            host.favoriteIcon(false, "Add")
            host.favoriteIcon(true, "Remove")
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
              host.savedFiltersNavigationIcon("Saved LTR")
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
              host.savedFiltersNavigationIcon("Saved RTL")
            }
          }
        }
      }

      fun ink(label: String): List<List<Boolean>> {
        val pixels =
          onNodeWithContentDescription(label)
            .assertWidthIsEqualTo(24.dp)
            .assertHeightIsEqualTo(24.dp)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
            .captureToImage()
            .toPixelMap()
        return List(pixels.height) { y -> List(pixels.width) { x -> pixels[x, y].red < 0.5f } }
      }

      val filled = ink("Favorites")
      val outline = ink("Add")
      assertEquals(filled, ink("Remove"))
      assertTrue(outline.flatten().count { it } in 1 until filled.flatten().count { it })
      assertTrue(ink("Catalog").flatten().any { it })
      val list = ink("Saved LTR")
      val mirrored = ink("Saved RTL")
      assertNotEquals(list, mirrored)
      assertEquals(list.map { it.reversed() }, mirrored)
    }
}
