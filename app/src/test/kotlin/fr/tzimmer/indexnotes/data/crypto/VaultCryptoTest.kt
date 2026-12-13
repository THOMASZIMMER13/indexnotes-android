package fr.tzimmer.indexnotes.data.crypto

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VaultCryptoTest {
  private val key = VaultCrypto.newKey()

  @Test
  fun `a note text comes back only with its key and its note`() {
    val sealed = VaultCrypto.encrypt(key, "note-1", "le code de la porte est 1234")

    assertFalse(sealed.contains("1234"))
    assertEquals("le code de la porte est 1234", VaultCrypto.decrypt(key, "note-1", sealed))
    assertNull(VaultCrypto.decrypt(key, "note-2", sealed))
    assertNull(VaultCrypto.decrypt(VaultCrypto.newKey(), "note-1", sealed))
  }

  @Test
  fun `a changed or damaged text is refused`() {
    val sealed = VaultCrypto.encrypt(key, "n", "texte")
    val tampered = sealed.dropLast(3) + (if (sealed.endsWith("AAA")) "BBB" else "AAA")

    assertNull(VaultCrypto.decrypt(key, "n", tampered))
    assertNull(VaultCrypto.decrypt(key, "n", "pas chiffré"))
  }

  @Test
  fun `the vault key is recovered with the code, typed in any form`() {
    val code = VaultCrypto.newCode()
    val wrapped = VaultCrypto.wrap(key, code)

    assertTrue(Regex("[A-Z2-9]{4}(-[A-Z2-9]{4}){5}").matches(code))
    assertArrayEquals(key, VaultCrypto.unwrap(wrapped, code.lowercase().replace("-", " ")))
    assertNull(VaultCrypto.unwrap(wrapped, VaultCrypto.newCode()))
    assertNull(VaultCrypto.unwrap("abc", code))
  }
}
