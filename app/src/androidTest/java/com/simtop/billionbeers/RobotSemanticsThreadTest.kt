package com.simtop.billionbeers

import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.simtop.billionbeers.testing.android.BaseTestRobot
import com.simtop.billionbeers.testing.android.withFailureScreenshot
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RobotSemanticsThreadTest {
  private val compose = createComposeRule()
  @get:Rule val failureScreenshots = withFailureScreenshot(compose)

  @Test
  fun screenAuditReportsRepeatedStateAndLabelsOnTheOwningControl() {
    fun control(tag: String) = Modifier.size(64.dp).testTag(tag).clickable {}

    compose.setContent {
      Column {
        Box(control("favorite").semantics { stateDescription = "Add to favorites" }) {
          Box(Modifier.semantics { contentDescription = "Add to favorites" })
        }
        Box(control("availability").semantics { stateDescription = "Disponible" }) {
          BasicText("Disponible")
        }
        Box(control("duplicate").semantics { contentDescription = "Search" }) {
          BasicText("Search")
        }
        Box(control("twoIcons").semantics { contentDescription = "Back" }) {
          Box(Modifier.semantics { contentDescription = "Back" })
        }
        Box(control("blank").semantics { contentDescription = " " })
      }
    }

    val failure =
      assertThrows(AssertionError::class.java) {
        BaseTestRobot(compose).assertInteractiveNodesAreAccessible()
      }
    val expected =
      mapOf(
        "favorite" to "state repeats label",
        "availability" to "state repeats label",
        "duplicate" to "content description repeats text",
        "twoIcons" to "repeated content description",
        "blank" to "missing label",
      )
    for ((tag, issue) in expected) {
      assertTrue(
        failure.message,
        failure.message.orEmpty().lines().any {
          "testTag=$tag," in it && issue in it
        },
      )
    }
  }

  @Test
  fun differentActionsCanShareALabelAndExposeDistinctState() {
    compose.setContent {
      Column {
        for (status in listOf("Available", "Out of stock")) {
          Box(Modifier.size(80.dp).clickable {}.semantics { stateDescription = status }) {
            BasicText("Toggle availability")
          }
        }
      }
    }
    BaseTestRobot(compose).assertInteractiveNodesAreAccessible()
  }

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
