package com.simtop.billionbeers.shared.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import billionbeers.shared.app.generated.resources.Res
import billionbeers.shared.app.generated.resources.catalog
import billionbeers.shared.app.generated.resources.no_results
import billionbeers.shared.app.generated.resources.result_count
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalTestApi::class)
class CatalogStringsTest {
  @Test
  fun catalogResourcesFollowTheHostLocaleAndKeepUserInput() {
    val original = Locale.getDefault()
    try {
      checkLocale("es-MX", "Catálogo", "1 resultado", "2 resultados")
      checkLocale("fr-CA", "Catalogue", "1 résultat", "2 résultats")
      checkLocale("en", "Catalog", "1 result", "2 results")
      checkLocale("de", "Catalog", "1 result", "2 results")
    } finally {
      Locale.setDefault(original)
    }
  }

  private fun checkLocale(tag: String, catalog: String, one: String, many: String) {
    Locale.setDefault(Locale.forLanguageTag(tag))
    runSkikoComposeUiTest {
      var labels = emptyList<String>()
      setContent {
        labels =
          listOf(
            stringResource(Res.string.catalog),
            pluralStringResource(Res.plurals.result_count, 1, 1),
            pluralStringResource(Res.plurals.result_count, 2, 2),
            stringResource(Res.string.no_results, "100% IPA"),
            missingImageText(),
            beerImageDescription("IPA"),
            catalogRowLabels("4,8", "20", true).abv,
          )
      }
      runOnIdle {
        assertEquals(listOf(catalog, one, many), labels.take(3))
        assertTrue(labels[3].contains("100% IPA"))
        if (tag == "es-MX") {
          assertEquals(listOf("Sin imagen", "Imagen de IPA", "Alcohol: 4,8%"), labels.drop(4))
        }
      }
    }
  }
}
