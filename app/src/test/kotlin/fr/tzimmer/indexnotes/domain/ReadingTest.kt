package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReadingTest {
  @Test
  fun `the lines of a note are read without their marks`() {
    val blocks = textBlocks("# Courses\n\n- [ ] Pain\n- [x] Lait\n- Beurre\n## Samedi\nMarché à 9 h\n#idées")

    assertEquals(
      listOf(
        TextBlock(BlockKind.HEADING, "Courses", 1),
        TextBlock(BlockKind.UNCHECKED, "Pain"),
        TextBlock(BlockKind.CHECKED, "Lait"),
        TextBlock(BlockKind.BULLET, "Beurre"),
        TextBlock(BlockKind.HEADING, "Samedi", 2),
        TextBlock(BlockKind.TEXT, "Marché à 9 h"),
        TextBlock(BlockKind.TEXT, "#idées"),
      ),
      blocks,
    )
  }

  @Test
  fun `the line of the cursor becomes a heading, then an ordinary line again`() {
    val heading = toggleHeading("Pain\nCourses\nLait", 7)

    assertEquals(TextEdit("Pain\n# Courses\nLait", 9), heading)
    assertEquals(TextEdit("Pain\nCourses\nLait", 7), toggleHeading(heading.text, heading.cursor))
  }

  @Test
  fun `the voice reads the title, then each line, in pieces between two words`() {
    val chunks = speechChunks("Courses", textBlocks("- [x] Pain\nun deux trois quatre"), "cochée", "non cochée", maxLength = 10)

    assertEquals(listOf("Courses", "Pain, cochée", "un deux", "trois", "quatre"), chunks)
  }
}
