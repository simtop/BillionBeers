package com.simtop.core.core

import kotlin.test.Test
import kotlin.test.assertFailsWith

class CatalogIdVisibilityTest {
  @Test
  fun `public copy cannot bypass the validated factory`() {
    assertFailsWith<NoSuchMethodException> {
      CatalogId::class.java.getMethod("copy", String::class.java)
    }
  }
}
