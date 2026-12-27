package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LinksTest {
  private fun note(
    id: String,
    title: String,
    body: String = "",
    updated: Long = 1,
    locked: Boolean = false,
  ) = Note(id, null, title, body, 0, updated, locked = locked)

  private val courses = note("c", "Courses")
  private val projet = note("p", "Projet été", "Voir [[courses]] et [[Réunion]], puis [[ Courses ]]", updated = 3)
  private val secret = note("s", "Secret", "[[Courses]]", locked = true)
  private val notes = listOf(courses, projet, secret)

  @Test
  fun `links are read once each, whatever their case`() {
    assertEquals(listOf("courses", "Réunion"), noteLinks(projet.body))
    assertEquals(emptyList<String>(), noteLinks("[[]] et [[\n]] et [crochet]"))
  }

  @Test
  fun `a link points to the note of that title, without accents or case`() {
    assertEquals("c", resolveLink("COURSES", notes, "Sans titre")?.id)
    assertEquals("p", resolveLink("projet ete", notes, "Sans titre")?.id)
    assertNull(resolveLink("Réunion", notes, "Sans titre"))
  }

  @Test
  fun `the notes mentioning a note are found, locked ones left out`() {
    assertEquals(listOf("p"), backlinks(courses, notes, "Sans titre").map { it.id })
  }

  @Test
  fun `the link under the cursor, and a link inserted at the cursor`() {
    val text = "Voir [[Courses]] demain"
    assertEquals("Courses", linkAt(text, 9))
    assertEquals("Courses", linkAt(text, 16))
    assertNull(linkAt(text, 2))

    val edit = insertLink("Voir  demain", 5, "Courses")
    assertEquals("Voir [[Courses]] demain", edit.text)
    assertEquals(16, edit.cursor)
  }

  @Test
  fun `the links follow a renamed note, and only them`() {
    val body = "Voir [[Courses]], [[courses ]] et [[Courses de Noël]]. Courses."

    assertEquals("Voir [[Marché]], [[Marché]] et [[Courses de Noël]]. Courses.", renameLinks(body, "Courses", "Marché"))
    assertEquals(false, canBeLinked("a [b]"))
    assertEquals(false, canBeLinked(" "))
    assertEquals(true, canBeLinked("Prix : 5 \$1"))
    assertEquals("[[5 \$1]]", renameLinks("[[a]]", "a", "5 \$1"))
  }
}
