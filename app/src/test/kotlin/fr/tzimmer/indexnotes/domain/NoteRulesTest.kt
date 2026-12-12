package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NoteRulesTest {
  private fun note(
    id: String,
    title: String = "",
    body: String = "",
    folderId: String? = null,
    created: Long = 0,
    updated: Long = 0,
    pinned: Boolean = false,
  ) = Note(id, folderId, title, body, created, updated, pinned)

  private fun folder(
    id: String,
    name: String,
    parentId: String? = null,
  ) = Folder(id, parentId, name, 0, 0)

  @Nested
  inner class Search {
    @Test
    fun `accents and capitals do not matter, words in any order`() {
      val n = note("1", title = "Courses de Noël", body = "Acheter du café et des œufs")

      assertTrue(matches(n, "noel"))
      assertTrue(matches(n, "CAFE courses"))
      assertFalse(matches(n, "thé"))
    }

    @Test
    fun `a locked note is found by its title only, and shows no excerpt`() {
      val locked = Note("1", null, "Codes", "le code de la porte est 1234", 0, 0, locked = true)

      assertTrue(matches(locked, "codes"))
      assertFalse(matches(locked, "porte"))
      assertEquals("", excerpt(locked))
    }

    @Test
    fun `an empty search matches every note`() {
      assertTrue(matches(note("1"), "   "))
    }
  }

  @Nested
  inner class Titles {
    @Test
    fun `the title, else the first line of text, else the fallback`() {
      assertEquals("Titre", displayTitle(note("1", title = " Titre "), "Nouvelle note"))
      assertEquals("Première ligne", displayTitle(note("2", body = "\n Première ligne \nSuite"), "Nouvelle note"))
      assertEquals("Nouvelle note", displayTitle(note("3"), "Nouvelle note"))
    }

    @Test
    fun `the excerpt does not repeat the line used as title`() {
      assertEquals("Suite", excerpt(note("1", body = "Première ligne\nSuite")))
      assertEquals("Première ligne Suite", excerpt(note("2", title = "T", body = "Première ligne\nSuite")))
    }
  }

  @Nested
  inner class Sorting {
    private val a = note("a", title = "Banane", created = 1, updated = 30)
    private val b = note("b", title = "abricot", created = 3, updated = 10)
    private val c = note("c", title = "Été", created = 2, updated = 20, pinned = true)

    @Test
    fun `pinned notes stay first in every order`() {
      SortOrder.entries.forEach { order -> assertEquals("c", sortNotes(listOf(a, b, c), order).first().id) }
    }

    @Test
    fun `each order sorts the others`() {
      assertEquals(listOf("c", "a", "b"), sortNotes(listOf(a, b, c), SortOrder.MODIFIED).map { it.id })
      assertEquals(listOf("c", "b", "a"), sortNotes(listOf(a, b, c), SortOrder.CREATED).map { it.id })
      assertEquals(listOf("c", "b", "a"), sortNotes(listOf(a, b, c), SortOrder.TITLE).map { it.id })
    }
  }

  @Nested
  inner class Tree {
    private val folders =
      listOf(
        folder("travail", "Travail"),
        folder("projets", "Projets", parentId = "travail"),
        folder("perso", "Perso"),
        folder("orphelin", "Orphelin", parentId = "disparu"),
      )
    private val notes =
      listOf(
        note("1", folderId = "travail"),
        note("2", folderId = "projets"),
        note("3", folderId = "projets"),
      )

    @Test
    fun `folders in reading order, each followed by its subfolders, with their depth`() {
      val tree = folderTree(folders, notes)

      assertEquals(listOf("orphelin", "perso", "travail", "projets"), tree.map { it.folder.id })
      assertEquals(listOf(0, 0, 0, 1), tree.map { it.depth })
    }

    @Test
    fun `a folder counts its notes and its subfolders' notes`() {
      val tree = folderTree(folders, notes).associateBy { it.folder.id }

      assertEquals(3, tree.getValue("travail").noteCount)
      assertEquals(2, tree.getValue("projets").noteCount)
      assertTrue(tree.getValue("travail").hasChildren)
      assertFalse(tree.getValue("projets").hasChildren)
    }

    @Test
    fun `a folder with all its subfolders`() {
      assertEquals(setOf("travail", "projets"), folderWithDescendants("travail", folders))
      assertEquals(setOf("perso"), folderWithDescendants("perso", folders))
    }
  }
}
