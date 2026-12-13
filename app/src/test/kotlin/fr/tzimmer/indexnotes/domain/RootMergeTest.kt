package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RootMergeTest {
  @Test
  fun `files only in the duplicate move to the kept folder`() {
    val merge = planRootMerge(emptyList(), listOf(MergeFile("d1", "note:a", 5), MergeFile("d2", null, 0)))

    assertEquals(listOf("d1", "d2"), merge.move)
    assertEquals(emptyList<String>(), merge.delete)
  }

  @Test
  fun `an item in both folders keeps its most recent version`() {
    val kept = listOf(MergeFile("k1", "note:a", 10), MergeFile("k2", "note:b", 10))
    val duplicate = listOf(MergeFile("d1", "note:a", 20), MergeFile("d2", "note:b", 5))

    val merge = planRootMerge(kept, duplicate)

    assertEquals(listOf("d1"), merge.move)
    assertEquals(listOf("k1", "d2"), merge.delete)
  }
}
