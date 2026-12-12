package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtraRulesTest {
  private val day = 24L * 60 * 60 * 1000

  @Test
  fun `the trash keeps 30 days`() {
    assertEquals(30, trashDaysLeft(deletedAt = 0, now = 0))
    assertEquals(20, trashDaysLeft(deletedAt = 0, now = 10 * day))
    assertEquals(0, trashDaysLeft(deletedAt = 0, now = 31 * day))
    assertFalse(isTrashExpired(deletedAt = 0, now = 29 * day))
    assertTrue(isTrashExpired(deletedAt = 0, now = 30 * day))
  }

  @Test
  fun `checklist items are read from the text`() {
    val body = "Courses\n- [ ] Pain\n- [x] Lait\n* [X] Œufs\nfin"

    assertEquals(
      listOf(ChecklistItem(1, "Pain", false), ChecklistItem(2, "Lait", true), ChecklistItem(3, "Œufs", true)),
      checklistItems(body),
    )
  }

  @Test
  fun `toggling an item changes only its mark`() {
    val body = "- [ ] Pain\n- [x] Lait"

    assertEquals("- [x] Pain\n- [x] Lait", toggleChecklistItem(body, 0))
    assertEquals("- [ ] Pain\n- [ ] Lait", toggleChecklistItem(body, 1))
    assertEquals(body, toggleChecklistItem(body, 5))
  }

  @Test
  fun `a new item goes at the end, unchecked`() {
    assertEquals("- [ ] Pain", addChecklistItem("", "Pain"))
    assertEquals("Courses\n- [ ] Pain", addChecklistItem("Courses\n", " Pain "))
  }

  @Test
  fun `a conflict copy is named after the note`() {
    assertEquals("Courses (conflit)", conflictTitle(" Courses ", "Pain"))
    assertEquals("Pain (conflit)", conflictTitle("", "\nPain\nLait"))
    assertEquals("Note (conflit)", conflictTitle("", ""))
  }

  @Test
  fun `markdown export and file name`() {
    val note = Note("1", null, "Courses: samedi", "- [ ] Pain", 0, 0)

    assertEquals("# Courses: samedi\n\n- [ ] Pain\n", toMarkdown(note, "Nouvelle note"))
    assertEquals("Courses  samedi.md", fileNameFor(note, "Nouvelle note"))
  }

  @Test
  fun `plain text export and file name`() {
    val note = Note("1", null, "Courses", "- [ ] Pain\n", 0, 0)

    assertEquals("Courses\n\n- [ ] Pain\n", toPlainText(note, "Nouvelle note"))
    assertEquals("Courses.txt", fileNameFor(note, "Nouvelle note", extension = "txt"))
  }
}
