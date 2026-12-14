package fr.tzimmer.indexnotes.data.crypto

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Lot3CryptoTest {
  private val key = VaultCrypto.newKey()

  @Test
  fun `the vault key is now wrapped with Argon2id, and the old wrapping still opens`() {
    val code = VaultCrypto.newCode()
    val wrapped = VaultCrypto.wrap(key, code)
    val old = VaultCrypto.wrapLegacy(key, code)

    assertTrue(wrapped.startsWith("a2.19456.2.1."))
    assertArrayEquals(key, VaultCrypto.unwrap(wrapped, code))
    assertArrayEquals(key, VaultCrypto.unwrap(old, code))
    assertNull(VaultCrypto.unwrap(wrapped, VaultCrypto.newCode()))
    // a file asking for absurd settings is refused instead of freezing the phone
    assertNull(VaultCrypto.unwrap(wrapped.replace("a2.19456.", "a2.99999999."), code))
  }

  @Test
  fun `an encrypted backup opens only with its password, and refuses any change`() {
    val zip = "PK contenu de la sauvegarde, avec le code 1234".toByteArray()
    val sealed = BackupCrypto.seal(zip, "mot de passe solide")

    assertTrue(BackupCrypto.isEncrypted(sealed))
    assertFalse(BackupCrypto.isEncrypted(zip))
    assertFalse(String(sealed, Charsets.ISO_8859_1).contains("1234"))
    assertArrayEquals(zip, BackupCrypto.open(sealed, "mot de passe solide"))
    assertNull(BackupCrypto.open(sealed, "mauvais"))

    val changedHeader =
      String(
        sealed,
        Charsets.ISO_8859_1,
      ).replaceFirst(" a2 19456.2.1 ", " a2 19456.3.1 ").toByteArray(Charsets.ISO_8859_1)
    assertNull(BackupCrypto.open(changedHeader, "mot de passe solide"))
    val changedEnd = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex] + 1).toByte() }
    assertNull(BackupCrypto.open(changedEnd, "mot de passe solide"))
  }

  @Test
  fun `open notes lock again after the chosen delay away from the app`() {
    assertTrue(AutoLock.shouldLock(leftAt = 0, now = 1, delayMinutes = 0))
    assertFalse(AutoLock.shouldLock(leftAt = 0, now = 59_000, delayMinutes = 1))
    assertTrue(AutoLock.shouldLock(leftAt = 0, now = 60_000, delayMinutes = 1))
  }
}
