package com.simtop.billionbeers.shared.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
        val strings = catalogStrings { it.toString() }
        labels =
          listOf(
            strings.chrome.list,
            strings.search.resultCount(1),
            strings.search.resultCount(2),
            strings.search.noResults("100% IPA"),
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
