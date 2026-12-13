package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.Moshi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EnvelopeTest {
  private val reader = EnvelopeReader(Moshi.Builder().build())
  private val note = """{"id":"n1","folderId":null,"title":"Courses","body":"Pain","createdAt":1,"updatedAt":2}"""

  private fun envelope(
    payload: String,
    format: Int = 2,
    hash: String? = sha256Hex(payload),
    enc: String = "",
  ): String {
    val escaped = payload.replace("\\", "\\\\").replace("\"", "\\\"")
    val sha = hash?.let { ",\"sha256\":\"$it\"" } ?: ""
    return """{"format":$format,"kind":"note","id":"n1","updatedAt":2$sha$enc,"payload":"$escaped"}"""
  }

  @Test
  fun `a format 1 file is read as it is`() {
    assertEquals(note, reader.unwrap(note))
  }

  @Test
  fun `a format 2 file gives its payload when its fingerprint matches`() {
    assertEquals(note, reader.unwrap(envelope(note)))
    assertEquals(note, reader.unwrap(envelope(note, hash = null)))
    assertNull(reader.unwrap(envelope(note, hash = sha256Hex("autre chose"))))
  }

  @Test
  fun `a newer format or an encrypted envelope is left for a later version`() {
    assertNull(reader.unwrap(envelope(note, format = 3)))
    assertNull(reader.unwrap(envelope(note, enc = ",\"enc\":{\"alg\":\"AES256_GCM\",\"keyId\":\"vault-1\"}")))
  }

  @Test
  fun `the fingerprint is the one Drive gives`() {
    assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256Hex(""))
  }
}
