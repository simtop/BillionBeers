package com.simtop.billionbeers.shared.app

import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

/** Render the real translations even on a developer machine with a different locale. */
abstract class CatalogLocaleTest(private val language: String = "en") {
  private val original = Locale.getDefault()

  @BeforeTest
  fun setCatalogLocale() {
    Locale.setDefault(Locale.forLanguageTag(language))
  }

  @AfterTest
  fun restoreCatalogLocale() {
    Locale.setDefault(original)
  }
}
