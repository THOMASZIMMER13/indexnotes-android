package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImportingTest {
  @Test
  fun `a markdown file takes its opening heading as title, or its file name`() {
    val withHeading = markdownToNote("Coffre/Travail/projet.md", "---\ntags: [a]\n---\n\n# Projet X\n\nPremière ligne\n")
    val withoutHeading = markdownToNote("Idées.txt", "${Char(0xFEFF)}Une idée\r\nUne autre")

    assertEquals(ImportedNote(listOf("Coffre", "Travail"), "Projet X", "Première ligne"), withHeading)
    assertEquals(ImportedNote(emptyList(), "Idées", "Une idée\nUne autre"), withoutHeading)
  }

  @Test
  fun `an html page gives its title and its text line by line`() {
    val html =
      "<html><head><title>Réunion &amp; suite</title><style>p{}</style></head>" +
        "<body><h1>Réunion</h1><p>Points :</p><ul><li>Budget</li><li>Planning&nbsp;2027</li></ul></body></html>"

    val note = htmlToNote("OneNote/Réunion.html", html)

    assertEquals("Réunion & suite", note.title)
    assertEquals(listOf("OneNote"), note.folderPath)
    assertEquals("Réunion\nPoints :\n\n- Budget\n- Planning 2027", note.body)
  }

  @Test
  fun `the shared top folder of an archive is left out`() {
    assertEquals(listOf(listOf("a.md"), listOf("B", "c.md")), withoutCommonRoot(listOf(listOf("V", "a.md"), listOf("V", "B", "c.md"))))
    assertEquals(listOf(listOf("a.md"), listOf("B", "c.md")), withoutCommonRoot(listOf(listOf("a.md"), listOf("B", "c.md"))))
  }

  @Test
  fun `keep checklists and labels become checkboxes and tags`() {
    assertEquals("- [ ] Pain\n- [x] Lait", keepChecklist(listOf("Pain" to false, "Lait" to true)))
    assertEquals("Texte\n\n#courses #mes-idées", withLabels("Texte", listOf("Courses", "Mes idées")))
  }
}
