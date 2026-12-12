package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.Moshi
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class SyncPayloadsTest {
  private val moshi = Moshi.Builder().build()

  @Test
  fun `a note goes to Drive and comes back the same, not to sync again`() {
    val note = NoteEntity("n1", "f1", "Courses", "Pain\nLait", 1, 2, pinned = true, deletedAt = null, dirty = true)
    val adapter = moshi.adapter(NotePayload::class.java)

    val back = requireNotNull(adapter.fromJson(adapter.toJson(note.toPayload()))).toEntity()

    // reçue de Drive : à jour, et sa version devient la référence de la prochaine synchronisation
    assertEquals(note.copy(dirty = false, syncedUpdatedAt = 2), back)
    assertFalse(back.dirty)
  }

  @Test
  fun `a deleted folder keeps its deletion on the way`() {
    val folder = FolderEntity("f1", null, "Travail", 1, 5, position = 0, deletedAt = 5, dirty = true)
    val adapter = moshi.adapter(FolderPayload::class.java)

    val back = requireNotNull(adapter.fromJson(adapter.toJson(folder.toPayload()))).toEntity()

    assertEquals(5L, back.deletedAt)
    assertEquals(folder.copy(dirty = false, syncedUpdatedAt = 5), back)
  }

  @Test
  fun `Drive's file list reads its app properties`() {
    val json =
      """{"files":[{"id":"x","appProperties":""" +
        """{"indexnotes":"1","kind":"note","entityId":"n1","updatedAt":"42"}}],"nextPageToken":"p2"}"""

    val list = requireNotNull(moshi.adapter(DriveFileList::class.java).fromJson(json))

    assertEquals("p2", list.nextPageToken)
    assertEquals(
      "n1",
      list.files
        .single()
        .appProperties
        ?.get("entityId"),
    )
  }
}
