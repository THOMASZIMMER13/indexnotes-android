package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TasksTest {
  private fun note(
    id: String,
    body: String,
    updated: Long,
    locked: Boolean = false,
  ) = Note(id, null, id, body, 0, updated, locked = locked)

  @Test
  fun `open tasks are gathered note by note, the latest first, without locked notes`() {
    val groups =
      openTasks(
        listOf(
          note("courses", "- [ ] Pain\n- [x] Lait\n- [ ] Beurre", 1),
          note("travail", "Réunion\n- [ ] Envoyer le compte rendu", 2),
          note("fini", "- [x] Tout", 3),
          note("secret", "- [ ] Caché", 4, locked = true),
        ),
      )

    assertEquals(listOf("travail", "courses"), groups.map { it.note.id })
    assertEquals(listOf("Pain", "Beurre"), groups[1].tasks.map { it.text })
    assertEquals(1, groups[0].tasks.single().line)
  }
}
