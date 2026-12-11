package com.simtop.core.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.CancellationException

class ObservabilityTest {

  @Test
  fun `typed analytics event reaches the in-memory recorder`() {
    val tracker = RecordingAnalyticsTracker()
    val event = AnalyticsEvent.SearchSubmitted(resultCount = 12)

    tracker.logEvent(event)

    assertEquals(listOf<AnalyticsEvent>(event), tracker.events)
  }

  @Test
  fun `analytics rejects negative result counts`() {
    assertFailsWith<IllegalArgumentException> {
      AnalyticsEvent.SearchSubmitted(resultCount = -1)
    }
  }

  @Test
  fun `analytics accepts zero results`() {
    assertEquals(0, AnalyticsEvent.SearchSubmitted(resultCount = 0).resultCount)
  }

  @Test
  fun `catalog ids reject URLs queries fragments and free-form text`() {
    assertEquals("42", CatalogId.from("42")?.value)
    assertNull(CatalogId.from("https://brewbuddy.dev/beers/42"))
    assertNull(CatalogId.from("42?query=secret"))
    assertNull(CatalogId.from("search text"))
  }

  @Test
  fun `catalog ids accept boundary lengths and the closed identifier alphabet`() {
    assertNull(CatalogId.from(""))
    assertEquals("a", CatalogId.from("a")?.value)

    val maximumLengthId = "a".repeat(64)
    assertEquals(maximumLengthId, CatalogId.from(maximumLengthId)?.value)
    assertNull(CatalogId.from("a".repeat(65)))
    assertEquals("beer-id_42", CatalogId.from("beer-id_42")?.value)
  }

  @Test
  fun `catalog ids reject punctuation and whitespace`() {
    listOf("a.b", "a/b", "a?b", " a", "a ", "a\tb", "a\nb").forEach { raw ->
      assertNull(CatalogId.from(raw), raw)
    }
  }

  @Test
  fun `typed diagnostic and context reach the crash recorder`() {
    val reporter = RecordingCrashReporter()
    val diagnostic =
      Diagnostic(
        area = DiagnosticArea.NETWORK,
        code = DiagnosticCode.NETWORK_UNAVAILABLE,
        level = DiagnosticLevel.ERROR,
      )
    val context = CrashContext(operation = ObservabilityOperation.LOAD_BEERS)

    reporter.record(diagnostic)
    reporter.log(diagnostic)
    reporter.setContext(context)

    assertEquals(listOf(diagnostic), reporter.recorded)
    assertEquals(listOf(diagnostic), reporter.logged)
    assertEquals(listOf(context), reporter.contexts)
  }

  @Test
  fun `logger records only structured diagnostics`() {
    val logger = RecordingLogger()
    val diagnostic =
      Diagnostic(
        area = DiagnosticArea.DATA_MAPPING,
        code = DiagnosticCode.MISSING_BEER_ID,
        level = DiagnosticLevel.WARNING,
      )

    logger.logSafely(LogTag.BEERS_MAPPER, diagnostic)

    assertEquals(DiagnosticLevel.WARNING, logger.diagnostic?.level)
    assertEquals(LogTag.BEERS_MAPPER, logger.tag)
    assertEquals(diagnostic, logger.diagnostic)
  }

  @Test
  fun `safe logging preserves every diagnostic severity`() {
    val logger = RecordingLogger()
    DiagnosticLevel.entries.forEach { level ->
      val diagnostic = Diagnostic(DiagnosticArea.NETWORK, DiagnosticCode.UNKNOWN, level)
      logger.logSafely(LogTag.BEERS_REMOTE_SOURCE, diagnostic)
      assertEquals(diagnostic, logger.diagnostic)
    }
  }

  @Test
  fun `safe logging ignores ordinary adapter failures`() {
    val logger = Logger { _, _ -> throw IllegalStateException("adapter") }
    logger.logSafely(
      LogTag.BEERS_REMOTE_SOURCE,
      Diagnostic(DiagnosticArea.NETWORK, DiagnosticCode.UNKNOWN, DiagnosticLevel.ERROR),
    )
  }

  @Test
  fun `safe logging propagates cancellation and fatal failures`() {
    val diagnostic =
      Diagnostic(DiagnosticArea.NETWORK, DiagnosticCode.UNKNOWN, DiagnosticLevel.ERROR)
    val cancellation = CancellationException("cancel")
    val cancelledLogger = Logger { _, _ -> throw cancellation }
    assertSame(
      cancellation,
      assertFailsWith<CancellationException> {
        cancelledLogger.logSafely(LogTag.BEERS_REMOTE_SOURCE, diagnostic)
      },
    )

    val fatalFailure = AssertionError("fatal")
    val fatalLogger = Logger { _, _ -> throw fatalFailure }
    assertSame(
      fatalFailure,
      assertFailsWith<AssertionError> {
        fatalLogger.logSafely(LogTag.BEERS_REMOTE_SOURCE, diagnostic)
      },
    )
  }

  private class RecordingAnalyticsTracker : AnalyticsTracker {
    val events = mutableListOf<AnalyticsEvent>()

    override fun logEvent(event: AnalyticsEvent) {
      events += event
    }
  }

  private class RecordingCrashReporter : CrashReporter {
    val recorded = mutableListOf<Diagnostic>()
    val logged = mutableListOf<Diagnostic>()
    val contexts = mutableListOf<CrashContext>()

    override fun record(diagnostic: Diagnostic) {
      recorded += diagnostic
    }

    override fun log(diagnostic: Diagnostic) {
      logged += diagnostic
    }

    override fun setContext(context: CrashContext) {
      contexts += context
    }
  }

  private class RecordingLogger : Logger {
    var tag: LogTag? = null
    var diagnostic: Diagnostic? = null

    override fun log(tag: LogTag, diagnostic: Diagnostic) {
      this.tag = tag
      this.diagnostic = diagnostic
    }
  }
}
