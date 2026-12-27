package fr.tzimmer.indexnotes.data.crypto

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SharedCryptoTest {
  @Test
  fun `the folder key opens only on the device it was wrapped for`() {
    val marine = SharedCrypto.newKeyPair()
    val thomas = SharedCrypto.newKeyPair()
    val key = SharedCrypto.newFolderKey()
    val wrapped = requireNotNull(SharedCrypto.wrapFor(marine.publicKey, key))

    assertArrayEquals(key, SharedCrypto.unwrap(marine, wrapped))
    assertNull(SharedCrypto.unwrap(thomas, wrapped))
    assertNull(SharedCrypto.unwrap(marine, wrapped.dropLast(4) + "AAAA"))
    assertNull(SharedCrypto.unwrap(marine, "pas une clé"))
  }

  @Test
  fun `the content opens with the folder key, for its own folder only`() {
    val key = SharedCrypto.newFolderKey()
    val sealed = SharedCrypto.seal(key, "dossier-1", """{"notes":[{"title":"Code","body":"1234"}]}""")

    assertFalse(sealed.contains("1234"))
    assertEquals("""{"notes":[{"title":"Code","body":"1234"}]}""", SharedCrypto.open(key, "dossier-1", sealed))
    assertNull(SharedCrypto.open(key, "dossier-2", sealed))
    assertNull(SharedCrypto.open(SharedCrypto.newFolderKey(), "dossier-1", sealed))
  }
}
