package fr.tzimmer.indexnotes.data.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebDavNameTest {
  private fun name(vararg more: Pair<String, String>) =
    WebDavName.of(
      mapOf(
        DriveApi.PROP_APP to DriveApi.APP_MARK,
        DriveApi.PROP_KIND to "note",
        DriveApi.PROP_ID to "a-1",
        DriveApi.PROP_UPDATED to "1700000000000",
      ) + more,
    )

  @Test
  fun `a name gives back every property`() {
    val written = name("noteId" to "n-2", "sealed" to "1", "version" to "42", "forked" to "7")
    assertEquals(written.properties, WebDavName.parse(written.text)?.properties)
    assertEquals(written.id, WebDavName.parse(written.text)?.id)
  }

  @Test
  fun `the item of a purged file keeps its colon, which file names refuse`() {
    val purged = WebDavName.of(name().properties + (DriveApi.PROP_KIND to "purged") + (DriveApi.PROP_ID to "note:a-1"))
    assertFalse(':' in purged.text)
    assertEquals("note:a-1", WebDavName.parse(purged.text)?.properties?.get(DriveApi.PROP_ID))
  }

  @Test
  fun `the id stays when the file is rewritten`() {
    val later = name(DriveApi.PROP_UPDATED to "1700000000999", "forked" to "3")
    assertEquals(name().id, later.id)
    assertTrue(later.isAfter(name()))
    assertFalse(name().isAfter(later))
  }

  @Test
  fun `a file created again is another one, of the same item`() {
    val first = name(WebDavName.CREATED to "0a1b2c3d")
    val again = name(WebDavName.CREATED to "4e5f6a7b")
    assertTrue(first.id != again.id)
    assertEquals(first.item, again.item)
  }

  @Test
  fun `two encryption keys are both kept`() {
    val key = name(DriveApi.PROP_KIND to "vault", DriveApi.PROP_ID to "vault").properties
    assertTrue(WebDavName.of(key + (WebDavName.CREATED to "1")).item != WebDavName.of(key + (WebDavName.CREATED to "2")).item)
  }

  @Test
  fun `the longest name fits in a Synology encrypted folder`() {
    val id = "123e4567-e89b-12d3-a456-426614174000"
    val mark = WebDavName.CREATED to "0a1b2c3d"
    val file = name(DriveApi.PROP_KIND to "attachment", DriveApi.PROP_ID to id, "noteId" to id, "sealed" to "1", mark)
    val purged = name(DriveApi.PROP_KIND to "purged", DriveApi.PROP_ID to "attachment:$id", "version" to "1700000000000", mark)
    for (name in listOf(file, purged)) assertTrue(name.text.length <= 143, name.text)
  }

  @Test
  fun `two devices keep the same one of two files of the same date`() {
    val one = name("forked" to "1")
    val two = name("forked" to "2")
    assertTrue(two.isAfter(one) != one.isAfter(two))
  }

  @Test
  fun `the files of others are left alone`() {
    for (other in listOf("photo.jpg", ".note~a~1.json", "notes.json", "note~a.json", "note~a~hier.json", "note~a~1.json.part", "")) {
      assertNull(WebDavName.parse(other), other)
    }
    assertNotNull(WebDavName.parse("note~a~1~z9.json"))
  }
}

class WebDavAddressTest {
  @Test
  fun `an address is completed and cleaned`() {
    assertEquals("https://nas.fr:5006/home", WebDavSettings.cleanAddress(" nas.fr:5006/home/ "))
    assertEquals("https://nas.fr/a%20b", WebDavSettings.cleanAddress("https://nas.fr/a b/"))
    assertEquals("https://nas.fr/dav", WebDavSettings.cleanAddress("https://moi:secret@nas.fr/dav?x=1#y"))
  }

  @Test
  fun `an address without encryption is refused`() {
    for (typed in listOf("http://nas.fr/home", "ftp://nas.fr", "", "   ", "https://")) assertNull(WebDavSettings.cleanAddress(typed), typed)
  }
}
