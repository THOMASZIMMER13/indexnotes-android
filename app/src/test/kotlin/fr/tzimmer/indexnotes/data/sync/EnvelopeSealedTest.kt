package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.Moshi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnvelopeSealedTest {
  private val reader = EnvelopeReader(Moshi.Builder().build())
  private val note = """{"id":"n1","folderId":null,"title":"Code","body":"1234","createdAt":1,"updatedAt":2,"locked":true}"""

  private fun sealed(payload: String) =
    reader.write(
      SyncEnvelope(ENVELOPE_FORMAT, "note", "n1", 2, sha256Hex(payload), EnvelopeEncryption(VAULT_ALG, VAULT_KEY_ID), payload),
    )

  @Test
  fun `a sealed note opens only with the vault key, for its own id`() {
    val file = sealed("CHIFFRE")
    val open: (String, String) -> String? = { id, text -> if (id == "n1" && text == "CHIFFRE") note else null }

    assertTrue(reader.isSealed(file))
    assertFalse(file.contains("Code"))
    assertNull(reader.unwrap(file))
    assertEquals(note, reader.unwrap(file, open))
  }

  @Test
  fun `a changed payload or an unknown key is refused`() {
    val file = sealed("CHIFFRE").replace("CHIFFRE", "CHIFFRA")
    assertNull(reader.unwrap(file) { _, _ -> note })

    val other =
      reader.write(SyncEnvelope(ENVELOPE_FORMAT, "note", "n1", 2, sha256Hex("X"), EnvelopeEncryption(VAULT_ALG, "dossier-partage"), "X"))
    assertNull(reader.unwrap(other) { _, _ -> note })
  }

  @Test
  fun `a format 2 file that is not sealed is read without a key`() {
    val file = reader.write(SyncEnvelope(ENVELOPE_FORMAT, "note", "n1", 2, sha256Hex(note), null, note))

    assertFalse(reader.isSealed(file))
    assertEquals(note, reader.unwrap(file))
  }
}
