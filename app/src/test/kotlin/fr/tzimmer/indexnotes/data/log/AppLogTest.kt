package fr.tzimmer.indexnotes.data.log

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppLogTest {
  @Test
  fun `tokens never reach the log`() {
    assertEquals("Authorization: Bearer ***", redactSecrets("Authorization: Bearer abc.DEF-123"))
    assertEquals("token ya29.*** expired", redactSecrets("token ya29.a0AfH6SMB_x-y expired"))
  }

  @Test
  fun `only the last entries are kept`() {
    assertEquals(listOf("3", "4"), keepLast(listOf("1", "2", "3", "4"), 2))
    assertEquals(listOf("1"), keepLast(listOf("1"), 2))
  }
}
