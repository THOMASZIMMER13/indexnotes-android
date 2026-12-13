package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SharePlanTest {
  private fun local(
    id: String,
    dirty: Boolean = false,
  ) = LocalRecord(id, SyncKind.NOTE, updatedAt = 1, dirty = dirty, base = 1)

  private fun remote(id: String) = RemoteRecord(id, SyncKind.NOTE, "file", updatedAt = 1)

  @Test
  fun aNoteMovedIntoTheShareIsNotTrashed() {
    val removals = planShareRemovals(listOf(local("a")), emptyList(), emptySet(), emptySet(), emptySet())

    assertEquals(emptyList<LocalRecord>(), removals.trashLocally)
  }

  @Test
  fun aNoteRemovedByTheOtherPersonGoesToTheTrashUnlessChangedHere() {
    val removals =
      planShareRemovals(listOf(local("a"), local("b", dirty = true)), emptyList(), setOf("note:a", "note:b"), emptySet(), emptySet())

    assertEquals(listOf("a"), removals.trashLocally.map { it.id })
  }

  @Test
  fun notesMovedOutOrPurgedLeaveTheFile() {
    val removals =
      planShareRemovals(emptyList(), listOf(remote("a"), remote("b"), remote("c")), setOf("note:a"), setOf("note:a"), setOf("note:b"))

    assertEquals(setOf("note:a", "note:b"), removals.dropFromFile)
  }

  @Test
  fun theFileIdIsReadFromALinkOrAlone() {
    val id = "1AbCdEfGhIjKlMnOpQrStUvWx_-9"

    assertEquals(id, driveFileId("https://drive.google.com/file/d/$id/view?usp=sharing"))
    assertEquals(id, driveFileId("https://thomaszimmer13.github.io/indexnotes-site/partage.html#file=$id"))
    assertEquals(id, driveFileId("  $id "))
    assertNull(driveFileId("https://example.com"))
  }
}
