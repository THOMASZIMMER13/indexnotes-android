package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PurgePlanTest {
  private val now = 1_000_000L

  private fun remote(
    id: String,
    updatedAt: Long,
    file: String = "file-$id",
  ) = RemoteRecord(id, SyncKind.NOTE, file, updatedAt)

  private fun local(
    id: String,
    updatedAt: Long,
    dirty: Boolean = false,
    trashed: Boolean = false,
    kind: SyncKind = SyncKind.NOTE,
  ) = PurgeCandidate(shareKey(kind, id), kind, updatedAt, dirty, trashed)

  private fun plan(
    pending: Map<String, PendingPurge> = emptyMap(),
    tombstones: List<Tombstone> = emptyList(),
    remote: List<RemoteRecord> = emptyList(),
    local: List<PurgeCandidate> = emptyList(),
    active: Set<String> = emptySet(),
    touched: Set<String> = emptySet(),
    at: Long = now,
  ) = planPurges(pending, tombstones, remote, local, active, touched, at)

  @Test
  fun `an item missing from Drive is never deleted here`() {
    val plan = plan(local = listOf(local("a", 10), local("b", 10, trashed = true)))

    assertTrue(plan.eraseHere.isEmpty())
    assertTrue(plan.eraseFiles.isEmpty())
  }

  @Test
  fun `a deletion made here is written on Drive and removes the file`() {
    val plan = plan(pending = mapOf("note:a" to PendingPurge(10)), remote = listOf(remote("a", 10), remote("b", 5)))

    assertEquals(listOf("file-a"), plan.eraseFiles)
    assertEquals(mapOf("note:a" to Burial(now, 10)), plan.bury)
    assertEquals(listOf("b"), plan.live.map { it.id })
  }

  @Test
  fun `an item changed on Drive since is not deleted`() {
    val plan = plan(pending = mapOf("note:a" to PendingPurge(10)), remote = listOf(remote("a", 11)))

    assertTrue(plan.eraseFiles.isEmpty())
    assertTrue(plan.bury.isEmpty())
    assertEquals(listOf("a"), plan.live.map { it.id })
  }

  @Test
  fun `without a confirmed version, a later file on Drive is someone else's`() {
    val pending = mapOf("note:a" to PendingPurge(null, upTo = 10))

    assertEquals(listOf("file-a"), plan(pending = pending, remote = listOf(remote("a", 9))).eraseFiles)
    assertTrue(plan(pending = pending, remote = listOf(remote("a", 11))).eraseFiles.isEmpty())
  }

  @Test
  fun `a note that received a file elsewhere is not deleted`() {
    val plan = plan(pending = mapOf("note:a" to PendingPurge(10)), remote = listOf(remote("a", 10)), touched = setOf("note:a"))

    assertTrue(plan.eraseFiles.isEmpty())
    assertTrue(plan.bury.isEmpty())
  }

  @Test
  fun `a deletion made elsewhere erases an unchanged note`() {
    val plan = plan(tombstones = listOf(Tombstone("note:a", "t", 500, 10)), local = listOf(local("a", 10)))

    assertEquals(listOf("note:a"), plan.eraseHere)
  }

  @Test
  fun `a note changed here, or more recent than the deleted one, is kept and dated after the deletion`() {
    val dead = listOf(Tombstone("note:a", "t", now + 5, 10))

    assertEquals(mapOf("note:a" to now + 6), plan(tombstones = dead, local = listOf(local("a", 12, dirty = true))).keepHere)
    assertEquals(mapOf("note:a" to now + 6), plan(tombstones = dead, local = listOf(local("a", 12))).keepHere)
  }

  @Test
  fun `a deleted folder that still holds a note is kept`() {
    val dead = listOf(Tombstone("folder:f", "t", 500, 10))
    val folder = listOf(local("f", 10, kind = SyncKind.FOLDER))

    assertEquals(setOf("folder:f"), plan(tombstones = dead, local = folder, active = setOf("folder:f")).keepHere.keys)
    assertEquals(listOf("folder:f"), plan(tombstones = dead, local = folder).eraseHere)
  }

  @Test
  fun `a note used again after its deletion loses its tombstone`() {
    val plan = plan(tombstones = listOf(Tombstone("note:a", "t", 500, 10)), remote = listOf(remote("a", 501)))

    assertEquals(listOf("t"), plan.eraseFiles)
    assertEquals(listOf("a"), plan.live.map { it.id })
  }

  @Test
  fun `files in double leave the most recent one`() {
    val plan = plan(remote = listOf(remote("a", 10, "old"), remote("a", 20, "new")))

    assertEquals(listOf("old"), plan.eraseFiles)
    assertEquals(listOf("new"), plan.live.map { it.fileId })
  }

  @Test
  fun `a tombstone is forgotten once every device has had the time to see it`() {
    val dead = listOf(Tombstone("note:a", "t", 0, 10))
    val day = 24L * 60 * 60 * 1000

    assertTrue(plan(tombstones = dead, at = TOMBSTONE_DAYS * day).eraseFiles.isEmpty())
    assertEquals(listOf("t"), plan(tombstones = dead, at = TOMBSTONE_DAYS * day + 1).eraseFiles)
  }

  @Test
  fun `a file joined to a note and missing from Drive is sent again`() {
    val plan =
      planAttachments(
        listOf(LocalAttachment("x", "n", sent = "gone", removed = false)),
        emptyList(),
        buried = emptySet(),
        mustSeal = emptySet(),
      )

    assertEquals(mapOf("x" to emptyList<String>()), plan.send)
    assertTrue(plan.forget.isEmpty())
  }

  @Test
  fun `a file joined to a note is forgotten only when it was removed somewhere`() {
    val here = listOf(LocalAttachment("x", "n", "f", removed = false), LocalAttachment("y", "n", "g", removed = true))
    val there = listOf(RemoteAttachment("x", "f", sealed = false), RemoteAttachment("y", "g", sealed = false))
    val plan = planAttachments(here, there, buried = setOf("x"), mustSeal = emptySet())

    assertEquals(listOf("x"), plan.forget)
    assertEquals(listOf("y"), plan.bury)
    assertEquals(setOf("f", "g"), plan.eraseFiles.toSet())
  }

  @Test
  fun `the readable file of a note locked since is replaced`() {
    val here = listOf(LocalAttachment("x", "n", "f", removed = false))
    val there = listOf(RemoteAttachment("x", "f", sealed = false))

    assertEquals(mapOf("x" to listOf("f")), planAttachments(here, there, emptySet(), mustSeal = setOf("n")).send)
  }
}
