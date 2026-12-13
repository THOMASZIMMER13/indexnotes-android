package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TagsTest {
  private fun note(
    title: String,
    body: String,
    locked: Boolean = false,
  ) = Note("1", null, title, body, 0, 0, locked = locked)

  @Test
  fun `tags are found at the start, after a space or punctuation, in lower case`() {
    assertEquals(setOf("courses", "idées", "projet-2027"), extractTags("#Courses à faire (#idées), voir #projet-2027."))
  }

  @Test
  fun `titles, links, code, numbers and words with a hash are not tags`() {
    val text = "# Titre\n## Sous-titre\nC# et &#39; et `#define`, https://site.fr/page#ancre, www.a.fr/#x, ticket #42"
    assertEquals(emptySet<String>(), extractTags(text))
  }

  @Test
  fun `a locked note only shows the tags of its title`() {
    assertEquals(setOf("perso"), noteTags(note("Codes #perso", "#secret", locked = true)))
  }

  @Test
  fun `tags are counted over the notes, alphabetically`() {
    val notes = listOf(note("", "#courses #été"), note("", "#Courses"))

    assertEquals(listOf(TagCount("courses", 2), TagCount("été", 1)), tagCounts(notes))
  }

  @Test
  fun `a typed name becomes a tag`() {
    assertEquals("mes-courses", tagFromInput(" #Mes courses "))
    assertNull(tagFromInput("123"))
  }

  @Test
  fun `a tag is inserted at the cursor with spaces around it`() {
    assertEquals(TextEdit("Pain #courses lait", 14), insertTag("Pain lait", 5, "courses"))
    assertEquals(TextEdit("Pain #courses ", 14), insertTag("Pain", 4, "courses"))
  }
}
