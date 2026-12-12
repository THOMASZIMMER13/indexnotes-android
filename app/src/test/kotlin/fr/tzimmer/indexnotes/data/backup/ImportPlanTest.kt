package fr.tzimmer.indexnotes.data.backup

import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImportPlanTest {
  private fun folder(
    id: String,
    name: String,
    parentId: String? = null,
    updatedAt: Long = 1,
  ) = FolderEntity(id, parentId, name, createdAt = 1, updatedAt = updatedAt, dirty = false)

  private fun note(
    id: String,
    title: String,
    folderId: String? = null,
    body: String = "",
    updatedAt: Long = 1,
  ) = NoteEntity(id, folderId, title, body, createdAt = 1, updatedAt = updatedAt, dirty = false)

  @Test
  fun `a new phone gets everything, marked to sync`() {
    val plan = planImport(emptyList(), emptyList(), listOf(folder("f", "Travail")), listOf(note("n", "Courses", "f")))

    assertEquals(1, plan.foldersAdded)
    assertEquals(1, plan.notesAdded)
    assertTrue(plan.notes.single().dirty)
    assertEquals("f", plan.notes.single().folderId)
  }

  @Test
  fun `the same note keeps its most recent version`() {
    val plan =
      planImport(
        existingFolders = emptyList(),
        existingNotes = listOf(note("n", "Ancien", updatedAt = 5), note("m", "Récent", updatedAt = 9)),
        backupFolders = emptyList(),
        backupNotes = listOf(note("n", "Nouveau", updatedAt = 7), note("m", "Vieux", updatedAt = 2)),
      )

    assertEquals(listOf("Nouveau"), plan.notes.map { it.title })
    assertEquals(1, plan.notesUpdated)
    assertEquals(1, plan.duplicatesSkipped)
  }

  @Test
  fun `a note already there under another id is not doubled`() {
    val plan =
      planImport(
        existingFolders = emptyList(),
        existingNotes = listOf(note("a", "Courses", body = "Pain")),
        backupFolders = emptyList(),
        backupNotes = listOf(note("b", "Courses", body = "Pain"), note("c", "Courses", body = "Lait")),
      )

    assertEquals(listOf("c"), plan.notes.map { it.id })
    assertEquals(1, plan.duplicatesSkipped)
  }

  @Test
  fun `a folder of the same name is merged, its subfolders and notes go into it`() {
    val plan =
      planImport(
        existingFolders = listOf(folder("mine", "Travail")),
        existingNotes = emptyList(),
        backupFolders = listOf(folder("sub", "Projets", parentId = "theirs"), folder("theirs", "travail")),
        backupNotes = listOf(note("n", "Plan", folderId = "theirs")),
      )

    assertEquals(listOf("sub"), plan.folders.map { it.id })
    assertEquals("mine", plan.folders.single().parentId)
    assertEquals("mine", plan.notes.single().folderId)
    assertEquals(1, plan.foldersAdded)
  }
}
