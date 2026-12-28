package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.update.UpdateProblem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReleaseFeedTest {
  @Test
  fun `a later version is newer, numbers being compared as numbers`() {
    assertTrue(isNewer("v0.3.1", "0.3.0"))
    assertTrue(isNewer("v0.10.0", "0.9.9"))
    assertTrue(isNewer("1.0.0", "0.99.99"))
    assertFalse(isNewer("v0.3.0", "0.3.0"))
    assertFalse(isNewer("v0.2.99", "0.3.0"))
  }

  @Test
  fun `a trial comes before the version it prepares, and is never proposed`() {
    assertTrue(isNewer("v0.3.0", "0.3.0 (essai 57)"))
    assertFalse(isNewer("v0.3.0", "0.4.0 (essai 57)"))
    assertFalse(isNewer("v0.4.0 (essai 58)", "0.3.0"))
    assertFalse(isNewer("v0.4.0-beta1", "0.3.0"))
  }

  @Test
  fun `what is not a version is never newer`() {
    for (name in listOf("", "indexnotes-latest", "v1", "1.2", "v99999999999.0.0", "x1.2.3")) assertFalse(isNewer(name, "0.3.0"), name)
    assertFalse(isNewer("v0.3.1", "dev"))
  }

  @Test
  fun `the notes are read without the marks of Markdown`() {
    val body = "## Nouveautés\r\n\r\n- **Rappels** plus sûrs\n* `ZIP` chiffré\n\n2 - 1 = 1"
    assertEquals(listOf("Nouveautés", "Rappels plus sûrs", "ZIP chiffré", "2 - 1 = 1"), notesOf(body))
    assertEquals(emptyList<String>(), notesOf(""))
  }

  @Test
  fun `only a newer APK of this app, by the same author, is accepted`() {
    val here = ApkIdentity("fr.tzimmer.indexnotes", 50, setOf("aa"))
    assertNull(refusal(here.copy(code = 51), here))
    assertEquals(UpdateProblem.DAMAGED, refusal(null, here))
    assertEquals(UpdateProblem.NOT_NEWER, refusal(here, here))
    assertEquals(UpdateProblem.NOT_NEWER, refusal(here.copy(code = 49), here))
    assertEquals(UpdateProblem.NOT_OURS, refusal(here.copy(code = 51, app = "fr.tzimmer.indexnotes.libre"), here))
    assertEquals(UpdateProblem.NOT_OURS, refusal(here.copy(code = 51, signers = setOf("bb")), here))
    assertEquals(UpdateProblem.NOT_OURS, refusal(here.copy(code = 51, signers = setOf("aa", "bb")), here))
    assertEquals(UpdateProblem.NOT_OURS, refusal(here.copy(code = 51, signers = emptySet()), here.copy(signers = emptySet())))
  }
}
