package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class SyncPlanTest {
  private fun local(
    id: String,
    updatedAt: Long,
    dirty: Boolean = true,
    kind: SyncKind = SyncKind.NOTE,
    empty: Boolean = false,
    base: Long? = null,
  ) = LocalRecord(id, kind, updatedAt, dirty, empty, base)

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
  fun `an empty note is never uploaded`() {
    assertTrue(planSync(listOf(local("a", 10, empty = true)), emptyList()).isEmpty())
  }

  @Test
  fun `folders come before notes`() {
    val plan = planSync(listOf(local("n", 10), local("f", 10, kind = SyncKind.FOLDER)), emptyList())

    assertEquals(listOf(SyncKind.FOLDER, SyncKind.NOTE), plan.map { it.kind })
  }

  @Test
  fun `a folder and a note with the same id are different items`() {
    val plan = planSync(listOf(local("x", 10, kind = SyncKind.FOLDER)), listOf(remote("x", 10, kind = SyncKind.NOTE)))

    assertEquals(2, plan.size)
  }

  @Test
  fun `an older version on Drive than the last known one never replaces the note`() {
    val expected = listOf(SyncAction.Upload("a", SyncKind.NOTE, "file-a", overOlder = true))

    assertEquals(expected, planSync(listOf(local("a", 20, dirty = false, base = 20)), listOf(remote("a", 10))))
    assertEquals(expected, planSync(listOf(local("a", 30, dirty = true, base = 20)), listOf(remote("a", 10))))
  }

  @Nested
  inner class WithoutBase {
    @Test
    fun `the most recent side wins`() {
      val old = listOf(local("a", 10, dirty = false))
      val recent = listOf(local("a", 20, dirty = false))

      assertEquals(listOf(SyncAction.Upload("a", SyncKind.NOTE, "file-a")), planSync(recent, listOf(remote("a", 10))))
      assertEquals(listOf(SyncAction.Download("a", SyncKind.NOTE, "file-a")), planSync(old, listOf(remote("a", 20))))
    }

    @Test
    fun `a note changed here is compared, whichever is the most recent`() {
      val conflict = listOf(SyncAction.Conflict("a", SyncKind.NOTE, "file-a"))

      assertEquals(conflict, planSync(listOf(local("a", 20)), listOf(remote("a", 10))))
      assertEquals(conflict, planSync(listOf(local("a", 10)), listOf(remote("a", 20))))
    }

    @Test
    fun `the same on both sides only records the base`() {
      assertEquals(listOf(SyncAction.MarkClean("a", SyncKind.NOTE, 10)), planSync(listOf(local("a", 10)), listOf(remote("a", 10))))
      assertEquals(
        listOf(SyncAction.MarkClean("a", SyncKind.NOTE, 10)),
        planSync(listOf(local("a", 10, dirty = false)), listOf(remote("a", 10))),
      )
    }
  }

  @Nested
  inner class WithBase {
    @Test
    fun `nothing changed anywhere, nothing to do`() {
      assertTrue(planSync(listOf(local("a", 10, dirty = false, base = 10)), listOf(remote("a", 10))).isEmpty())
    }

    @Test
    fun `changed on Drive only is downloaded, whatever the phones' clocks`() {
      // Drive's version is "older" by the clock but it is not the one this phone knew
      assertEquals(
        listOf(SyncAction.Download("a", SyncKind.NOTE, "file-a")),
        planSync(listOf(local("a", 50, dirty = false, base = 10)), listOf(remote("a", 30))),
      )
    }

    @Test
    fun `changed on the phone only is uploaded`() {
      assertEquals(
        listOf(SyncAction.Upload("a", SyncKind.NOTE, "file-a")),
        planSync(listOf(local("a", 20, base = 10)), listOf(remote("a", 10))),
      )
    }

    @Test
    fun `a note changed on both sides keeps both versions`() {
      assertEquals(
        listOf(SyncAction.Conflict("a", SyncKind.NOTE, "file-a")),
        planSync(listOf(local("a", 20, base = 10)), listOf(remote("a", 30))),
      )
    }

    @Test
    fun `a folder changed on both sides keeps the most recent change`() {
      assertEquals(
        listOf(SyncAction.Download("f", SyncKind.FOLDER, "file-f")),
        planSync(listOf(local("f", 20, kind = SyncKind.FOLDER, base = 10)), listOf(remote("f", 30, kind = SyncKind.FOLDER))),
      )
    }
  }
}
