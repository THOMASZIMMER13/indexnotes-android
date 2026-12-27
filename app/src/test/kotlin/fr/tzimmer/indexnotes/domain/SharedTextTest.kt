package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SharedTextTest {
  private val own = "fr.tzimmer.indexnotes"

  @Test
  fun `a file of another app is read`() {
    assertTrue(isReadableShare("content", "com.android.providers.downloads.documents", own))
    assertTrue(isReadableShare("content", "fr.tzimmer.other.files", own))
  }

  @Test
  fun `the files of IndexNotes itself are refused`() {
    assertFalse(isReadableShare("file", "", own))
    assertFalse(isReadableShare("file", null, own))
    assertFalse(isReadableShare("content", "$own.files", own))
    assertFalse(isReadableShare("content", "10@$own.files", own))
    assertFalse(isReadableShare("content", null, own))
    assertFalse(isReadableShare(null, null, own))
  }
}
