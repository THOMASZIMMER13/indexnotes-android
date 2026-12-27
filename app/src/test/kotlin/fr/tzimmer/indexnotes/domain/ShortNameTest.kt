package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShortNameTest {
  @Test
  fun `a short name stays as it is`() {
    assertEquals("contrat.pdf", shortName("contrat.pdf", 116))
  }

  @Test
  fun `a long name keeps its extension and fits, whatever the alphabet`() {
    for (letter in listOf("a", "é", "文", "\uD83D\uDE00")) {
      val name = shortName(letter.repeat(200) + ".pdf", 116)
      assertTrue(name.endsWith(".pdf"), name)
      assertTrue(name.toByteArray().size in 100..116, "$letter: ${name.toByteArray().size}")
      // nothing cut in the middle of a character
      assertEquals(name, String(name.toByteArray()))
    }
  }

  @Test
  fun `a duration is split in hours, minutes and seconds`() {
    assertEquals(SpokenDuration(0, 0, 0), spokenDuration(-4))
    assertEquals(SpokenDuration(0, 1, 5), spokenDuration(65))
    assertEquals(SpokenDuration(2, 0, 1), spokenDuration(7_201))
  }
}
