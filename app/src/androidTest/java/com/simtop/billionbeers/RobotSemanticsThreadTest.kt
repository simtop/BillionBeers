package com.simtop.billionbeers

import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.testing.android.BaseTestRobot
import com.simtop.billionbeers.testing.android.withFailureScreenshot
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RobotSemanticsThreadTest {
  private val compose = createComposeRule()
  @get:Rule val failureScreenshots = withFailureScreenshot(compose)

  @Test
  fun clickingAndInspectingMergedLabelsStaysOnMain() {
    val merges = AtomicInteger()
    val clicks = AtomicInteger()
    val probe =
      SemanticsPropertyKey<Boolean>("MergeThread") { _, child ->
        check(Looper.myLooper() == Looper.getMainLooper()) { "Merged semantics read off main" }
        merges.incrementAndGet()
        child
      }
    compose.setContent {
      Box(
        Modifier.size(80.dp)
          .testTag("style")
          .semantics { contentDescription = "Select style" }
          .clickable { clicks.incrementAndGet() }
      ) {
        BasicText("IPA", Modifier.semantics { this[probe] = true })
      }
    }

    compose.runOnIdle { merges.set(0) }
    BaseTestRobot(compose).apply {
      clickOnNodeWithText("IPA")
      clickOnNodeWithTag("style")
      clickOnNodeWithContentDescription("Select style")
    }
    assertTrue(merges.get() > 0)
    assertEquals(3, clicks.get())
  }
}
