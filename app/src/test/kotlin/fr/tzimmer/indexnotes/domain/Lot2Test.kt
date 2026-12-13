package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class Lot2Test {
  @Test
  fun `Ctrl shortcuts give their command`() {
    assertEquals(Command.PALETTE, commandForKey(ctrl = true, shift = false, key = 'K'))
    assertEquals(Command.NEW_NOTE, commandForKey(ctrl = true, shift = false, key = 'n'))
    assertEquals(Command.SETTINGS, commandForKey(ctrl = true, shift = false, key = ','))
    assertEquals(Command.HOME, commandForKey(ctrl = true, shift = true, key = 'h'))
    assertNull(commandForKey(ctrl = true, shift = false, key = 'h'))
    assertNull(commandForKey(ctrl = false, shift = false, key = 'k'))
  }

  @Test
  fun `the palette ranks labels starting with the typed text first, and forgives a mistake`() {
    val labels = listOf("Nouvelle note", "Toutes les notes", "Tâches et actions", "Réglages")

    assertEquals(labels, rankByLabel(labels, " ") { it })
    assertEquals(listOf("Nouvelle note", "Toutes les notes"), rankByLabel(labels, "no") { it })
    assertEquals(listOf("Tâches et actions"), rankByLabel(labels, "taches") { it })
    assertEquals(listOf("Réglages"), rankByLabel(labels, "reglage") { it })
    assertEquals(listOf("Tâches et actions"), rankByLabel(labels, "actins") { it })
  }

  @Test
  fun `verbosity decides what is read for a note`() {
    val marks = listOf("épinglée")
    assertEquals(
      "Courses, modifiée hier, Pain et beurre, épinglée",
      noteSpeech("Courses", "modifiée hier", "Pain et beurre", null, marks, Verbosity.DETAILED),
    )
    assertEquals("Courses, modifiée hier, épinglée", noteSpeech("Courses", "modifiée hier", "Pain", null, marks, Verbosity.NORMAL))
    assertEquals("Courses, épinglée", noteSpeech("Courses", "modifiée hier", "Pain", null, marks, Verbosity.BRIEF))
    assertEquals("Courses, trouvé : beurre", noteSpeech("Courses", "hier", "", "trouvé : beurre", emptyList(), Verbosity.BRIEF))
  }

  @Test
  fun `block navigation goes from line to line, or from heading to heading`() {
    val text = "# Courses\nPain\n\n- [ ] Beurre\n## Travail\nRéunion"

    assertEquals(listOf(0, 10, 16, 29, 40), blockStops(text).map { it.start })
    assertEquals(10, nearbyBlock(text, 0, forward = true, headingsOnly = false)?.start)
    assertEquals("Beurre", nearbyBlock(text, 12, forward = true, headingsOnly = false)?.block?.text)
    assertEquals("Travail", nearbyBlock(text, 2, forward = true, headingsOnly = true)?.block?.text)
    assertEquals("Courses", nearbyBlock(text, 30, forward = false, headingsOnly = true)?.block?.text)
    assertNull(nearbyBlock(text, text.length, forward = true, headingsOnly = false))
    assertNull(nearbyBlock(text, 3, forward = false, headingsOnly = false))
  }
}
