package fr.tzimmer.indexnotes.data.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The encryption of locked notes, in plain Java crypto (tested without a phone).
 *
 * - Each locked note's text is encrypted with AES-256-GCM and the "vault key", random, made once.
 *   The note id is bound to it (associated data): a text cannot be moved to another note.
 * - The vault key travels to the other devices only wrapped by the recovery code: AES-GCM with a
 *   key derived from the code by PBKDF2-SHA256. Neither Google nor anyone with the Drive can read it.
 */
object VaultCrypto {
  const val KEY_BYTES = 32
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private const val SALT_BYTES = 16
  const val ITERATIONS = 210_000
  private const val PREFIX = "v1."
  private const val ARGON = "a2."
  private const val ARGON_PARTS = 6
  private const val SETTINGS_PARTS = 3

  // no 0/O, 1/I/L: a code read aloud or typed with a braille display is not misread
  private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
  private const val CODE_LENGTH = 24
  private const val GROUP = 4

  private val random = SecureRandom()
  private val b64 = Base64.getEncoder()
  private val unb64 = Base64.getDecoder()

  fun newKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

  /** A recovery code of 24 characters (about 119 bits), in groups: "ABCD-EFGH-…". */
  fun newCode(): String =
    (1..CODE_LENGTH)
      .map {
        ALPHABET[random.nextInt(ALPHABET.length)]
      }.chunked(GROUP)
      .joinToString("-") { it.joinToString("") }

  /** The code as typed, without spaces, dashes or case: " abcd efgh " gives "ABCDEFGH". */
  fun normalizeCode(code: String): String = code.uppercase().filter { it in ALPHABET }

  /** The text of a note, encrypted: "v1.<iv>.<ciphertext>". */
  fun encrypt(
    key: ByteArray,
    noteId: String,
    text: String,
  ): String {
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val cipher = gcm(Cipher.ENCRYPT_MODE, key, iv)
    cipher.updateAAD(noteId.toByteArray())
    val sealed = cipher.doFinal(text.toByteArray())
    return PREFIX + b64.encodeToString(iv) + "." + b64.encodeToString(sealed)
  }

  /** The text back, or null if the key, the note or the text do not match. */
  fun decrypt(
    key: ByteArray,
    noteId: String,
    sealed: String,
  ): String? =
    try {
      val parts = sealed.removePrefix(PREFIX).split('.')
      require(sealed.startsWith(PREFIX) && parts.size == 2)
      val cipher = gcm(Cipher.DECRYPT_MODE, key, unb64.decode(parts[0]))
      cipher.updateAAD(noteId.toByteArray())
      String(cipher.doFinal(unb64.decode(parts[1])))
    } catch (error: GeneralSecurityException) {
      null
    } catch (error: IllegalArgumentException) {
      null
    }

  /**
   * The vault key wrapped by the recovery code, as stored on Drive, the key of the code made by
   * Argon2id: "a2.<memory>.<passes>.<lanes>.salt.iv.ciphertext".
   */
  fun wrap(
    key: ByteArray,
    code: String,
  ): String {
    val settings = Argon2Settings()
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val sealed = gcm(Cipher.ENCRYPT_MODE, PasswordKey.derive(normalizeCode(code), salt, settings), iv).doFinal(key)
    return ARGON + settings.encode() + "." + listOf(salt, iv, sealed).joinToString(".") { b64.encodeToString(it) }
  }

  /** The first wrapping, with PBKDF2: "salt.iv.ciphertext" (kept to test that it still opens). */
  internal fun wrapLegacy(
    key: ByteArray,
    code: String,
  ): String {
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val sealed = gcm(Cipher.ENCRYPT_MODE, derive(code, salt), iv).doFinal(key)
    return listOf(salt, iv, sealed).joinToString(".") { b64.encodeToString(it) }
  }

  /** The vault key, or null when the code is wrong; both wrappings are read. */
  fun unwrap(
    wrapped: String,
    code: String,
  ): ByteArray? =
    try {
      if (wrapped.startsWith(ARGON)) {
        val parts = wrapped.removePrefix(ARGON).split('.')
        require(parts.size == ARGON_PARTS)
        val settings = requireNotNull(Argon2Settings.decode(parts[0], parts[1], parts[2]))
        val (salt, iv, sealed) = parts.drop(SETTINGS_PARTS).map { unb64.decode(it) }
        gcm(Cipher.DECRYPT_MODE, PasswordKey.derive(normalizeCode(code), salt, settings), iv).doFinal(sealed)
      } else {
        val (salt, iv, sealed) = wrapped.split('.').map { unb64.decode(it) }
        gcm(Cipher.DECRYPT_MODE, derive(code, salt), iv).doFinal(sealed)
      }
    } catch (error: GeneralSecurityException) {
      null
    } catch (error: IllegalArgumentException) {
      null
    } catch (error: IndexOutOfBoundsException) {
      null
    }

  private fun derive(
    code: String,
    salt: ByteArray,
  ): ByteArray {
    val spec = PBEKeySpec(normalizeCode(code).toCharArray(), salt, ITERATIONS, KEY_BYTES * 8)
    return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
  }

  private fun gcm(
    mode: Int,
    key: ByteArray,
    iv: ByteArray,
  ): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv)) }
}
