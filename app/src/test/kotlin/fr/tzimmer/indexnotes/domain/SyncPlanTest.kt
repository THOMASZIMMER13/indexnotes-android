package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncPlanTest {
  private fun local(
    id: String,
    updatedAt: Long,
    dirty: Boolean = true,
    kind: SyncKind = SyncKind.NOTE,
    empty: Boolean = false,
  ) = LocalRecord(id, kind, updatedAt, dirty, empty)

  private fun remote(
    id: String,
    updatedAt: Long,
    kind: SyncKind = SyncKind.NOTE,
  ) = RemoteRecord(id, kind, "file-$id", updatedAt)

  @Test
  fun `only on the phone is uploaded as a new file`() {
    assertEquals(listOf(SyncAction.Upload("a", SyncKind.NOTE, fileId = null)), planSync(listOf(local("a", 10)), emptyList()))
  }

  @Test
  fun `only on Drive is downloaded`() {
    assertEquals(listOf(SyncAction.Download("a", SyncKind.NOTE, "file-a")), planSync(emptyList(), listOf(remote("a", 10))))
  }

  @Test
  fun `the most recent side wins`() {
    assertEquals(
      listOf(SyncAction.Upload("a", SyncKind.NOTE, "file-a")),
      planSync(listOf(local("a", 20)), listOf(remote("a", 10))),
    )
    // modified on the phone but older than Drive's version: Drive's wins
    assertEquals(
      listOf(SyncAction.Download("a", SyncKind.NOTE, "file-a")),
      planSync(listOf(local("a", 10, dirty = true)), listOf(remote("a", 20))),
    )
  }

  @Test
  fun `the same on both sides transfers nothing, only clears the dirty mark`() {
    assertEquals(listOf(SyncAction.MarkClean("a", SyncKind.NOTE, 10)), planSync(listOf(local("a", 10)), listOf(remote("a", 10))))
    assertTrue(planSync(listOf(local("a", 10, dirty = false)), listOf(remote("a", 10))).isEmpty())
  }

  @Test
  fun `an empty note is never uploaded`() {
    assertTrue(planSync(listOf(local("a", 10, empty = true)), emptyList()).isEmpty())
  }

  @Test
  fun `folders come before notes`() {
    val plan = planSync(listOf(local("n", 10), local("f", 10, kind = SyncKind.FOLDER)), emptyList())

    assertEquals(listOf(SyncKind.FOLDER, SyncKind.NOTE), plan.map { it.kind })
  }

  @Test
  fun `a folder and a note may share nothing but their kind decides the match`() {
    val plan = planSync(listOf(local("x", 10, kind = SyncKind.FOLDER)), listOf(remote("x", 10, kind = SyncKind.NOTE)))

    assertEquals(2, plan.size)
  }
}
