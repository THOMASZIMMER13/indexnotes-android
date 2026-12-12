package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WritingTest {
  @Test
  fun `a bullet goes on the cursor's line, and comes off`() {
    val added = toggleBullet("Courses\nPain\nLait", cursor = 10)

    assertEquals(TextEdit("Courses\n- Pain\nLait", 12), added)
    assertEquals(TextEdit("Courses\nPain\nLait", 10), toggleBullet(added.text, added.cursor))
  }

  @Test
  fun `a bullet works on the first and the last line`() {
    assertEquals(TextEdit("- Pain", 2), toggleBullet("Pain", 0))
    assertEquals(TextEdit("A\n- ", 4), toggleBullet("A\n", 2))
  }

  @Test
  fun `a checkbox line keeps its own dash`() {
    assertEquals(TextEdit("- [ ] Pain", 3), toggleBullet("- [ ] Pain", 3))
  }

  @Test
  fun `words are counted, punctuation is not`() {
    assertEquals(0, wordCount("  "))
    // « L'été » et « c'est » comptent chacun pour un mot
    assertEquals(4, wordCount("L'été, c'est 2 mois !"))
  }

  @Test
  fun `typing without a pause is one undo step`() {
    val history = EditHistory<String>()
    history.record("", now = 0)
    history.record("a", now = 300)
    history.record("ab", now = 600)

    assertEquals("", history.undo("abc"))
    assertFalse(history.canUndo)
    assertEquals("abc", history.redo(""))
  }

  @Test
  fun `a pause starts a new step, and a new change clears redo`() {
    val history = EditHistory<String>()
    history.record("", now = 0)
    history.record("Pain", now = 5_000)

    assertEquals("Pain", history.undo("Pain lait"))
    assertTrue(history.canRedo)
    history.record("Pain", now = 9_000)
    assertFalse(history.canRedo)
    assertNull(history.redo("x"))
  }
}
