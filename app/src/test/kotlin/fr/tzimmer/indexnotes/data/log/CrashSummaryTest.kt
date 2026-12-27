package fr.tzimmer.indexnotes.data.log

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CrashSummaryTest {
  @Test
  fun `a crash is noted with its kind and its place, never its message`() {
    val summary = crashSummary(IllegalStateException("le texte de ma note", IllegalArgumentException("secret")))

    assertTrue(summary.startsWith("IllegalStateException / IllegalArgumentException ; CrashSummaryTest."), summary)
    assertFalse("note" in summary.substringBefore(";") || "secret" in summary)
  }
}
