package fr.tzimmer.indexnotes.data.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A backup protected by a password: the whole ZIP encrypted with AES-256-GCM, the key made from
 * the password by Argon2id. The file starts with one line of text, then the encrypted bytes:
 * `INDEXNOTES-CHIFFRE a2 <memory>.<passes>.<lanes> <salt> <iv>`. That line is also checked by
 * the encryption, so it cannot be changed without the file being refused.
 */
object BackupCrypto {
  private const val MAGIC = "INDEXNOTES-CHIFFRE"
  private const val SALT_BYTES = 16
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private const val MAX_HEADER = 256

  private val random = SecureRandom()
  private val b64 = Base64.getEncoder()
  private val unb64 = Base64.getDecoder()

  /** The file starts like an encrypted backup. */
  fun isEncrypted(data: ByteArray): Boolean = data.size > MAGIC.length && String(data, 0, MAGIC.length, Charsets.US_ASCII) == MAGIC

  fun seal(
    zip: ByteArray,
    password: String,
    settings: Argon2Settings = Argon2Settings(),
  ): ByteArray {
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val header = "$MAGIC a2 ${settings.encode()} ${b64.encodeToString(salt)} ${b64.encodeToString(iv)}\n".toByteArray(Charsets.US_ASCII)
    val cipher = gcm(Cipher.ENCRYPT_MODE, PasswordKey.derive(password, salt, settings), iv)
    cipher.updateAAD(header)
    return header + cipher.doFinal(zip)
  }

  /** The ZIP back, or null when the password is wrong or the file damaged. */
  fun open(
    data: ByteArray,
    password: String,
  ): ByteArray? =
    try {
      val end = data.indexOf('\n'.code.toByte()).takeIf { it in 1..MAX_HEADER } ?: return null
      val header = data.copyOfRange(0, end + 1)
      val parts = String(header, Charsets.US_ASCII).trim().split(' ')
      if (parts.size != 5 || parts[0] != MAGIC || parts[1] != "a2") return null
      val numbers = parts[2].split('.')
      if (numbers.size != 3) return null
      val settings = Argon2Settings.decode(numbers[0], numbers[1], numbers[2]) ?: return null
      val key = PasswordKey.derive(password, unb64.decode(parts[3]), settings)
      val cipher = gcm(Cipher.DECRYPT_MODE, key, unb64.decode(parts[4]))
      cipher.updateAAD(header)
      cipher.doFinal(data, end + 1, data.size - end - 1)
    } catch (error: GeneralSecurityException) {
      null
    } catch (error: IllegalArgumentException) {
      null
    }

  private fun gcm(
    mode: Int,
    key: ByteArray,
    iv: ByteArray,
  ): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv)) }
}
