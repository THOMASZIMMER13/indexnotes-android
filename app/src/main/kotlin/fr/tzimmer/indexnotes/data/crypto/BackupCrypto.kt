package fr.tzimmer.indexnotes.data.crypto

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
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
 *
 * Since the backups hold the files joined to notes, they are written as `a3`: the same, but in
 * pieces of 1 MB, each encrypted with the number of its place and a mark on the last one. Hundreds
 * of megabytes pass without being held in memory, and a cut or reordered file is refused.
 */
object BackupCrypto {
  private const val MAGIC = "INDEXNOTES-CHIFFRE"
  private const val SALT_BYTES = 16
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private const val MAX_HEADER = 256
  private const val PREFIX_BYTES = 7
  private const val PIECE = 1024 * 1024
  private const val SEALED_PIECE = PIECE + TAG_BITS / 8

  private val random = SecureRandom()
  private val b64 = Base64.getEncoder()
  private val unb64 = Base64.getDecoder()

  /** The file starts like an encrypted backup. */
  fun isEncrypted(data: ByteArray): Boolean = data.size > MAGIC.length && String(data, 0, MAGIC.length, Charsets.US_ASCII) == MAGIC

  /** Encrypts [input] into [output], piece by piece. */
  fun seal(
    input: InputStream,
    output: OutputStream,
    password: String,
    settings: Argon2Settings = Argon2Settings(),
  ) {
    val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    val prefix = ByteArray(PREFIX_BYTES).also(random::nextBytes)
    val header = "$MAGIC a3 ${settings.encode()} ${b64.encodeToString(salt)} ${b64.encodeToString(prefix)}\n".toByteArray(Charsets.US_ASCII)
    val key = PasswordKey.derive(password, salt, settings)
    output.write(header)
    var piece = input.readUpTo(PIECE)
    var index = 0
    while (true) {
      val next = if (piece.size < PIECE) ByteArray(0) else input.readUpTo(PIECE)
      val last = next.isEmpty()
      val cipher = gcm(Cipher.ENCRYPT_MODE, key, pieceIv(prefix, index, last))
      cipher.updateAAD(header)
      output.write(cipher.doFinal(piece))
      if (last) return
      piece = next
      index++
    }
  }

  /**
   * Decrypts [input] (an encrypted backup, any version) into [output]; false when the password is
   * wrong or the file damaged: what was written must then be thrown away.
   */
  fun open(
    input: InputStream,
    output: OutputStream,
    password: String,
  ): Boolean {
    val header = readHeader(input) ?: return false
    val parts = String(header, Charsets.US_ASCII).trim().split(' ')
    if (parts.getOrNull(1) == "a2") {
      output.write(open(header + input.readBytes(), password) ?: return false)
      return true
    }
    return try {
      if (parts.size != 5 || parts[0] != MAGIC || parts[1] != "a3") return false
      val numbers = parts[2].split('.')
      if (numbers.size != 3) return false
      val settings = Argon2Settings.decode(numbers[0], numbers[1], numbers[2]) ?: return false
      val prefix = unb64.decode(parts[4])
      if (prefix.size != PREFIX_BYTES) return false
      val key = PasswordKey.derive(password, unb64.decode(parts[3]), settings)
      var piece = input.readUpTo(SEALED_PIECE)
      var index = 0
      while (true) {
        val next = if (piece.size < SEALED_PIECE) ByteArray(0) else input.readUpTo(SEALED_PIECE)
        val last = next.isEmpty()
        val cipher = gcm(Cipher.DECRYPT_MODE, key, pieceIv(prefix, index, last))
        cipher.updateAAD(header)
        output.write(cipher.doFinal(piece))
        if (last) return true
        piece = next
        index++
      }
      @Suppress("UNREACHABLE_CODE")
      false
    } catch (error: GeneralSecurityException) {
      false
    } catch (error: IllegalArgumentException) {
      false
    }
  }

  private fun readHeader(input: InputStream): ByteArray? {
    val line = ByteArrayOutputStream()
    while (line.size() <= MAX_HEADER) {
      val byte = input.read()
      if (byte < 0) return null
      line.write(byte)
      if (byte == '\n'.code) return line.toByteArray()
    }
    return null
  }

  private fun InputStream.readUpTo(size: Int): ByteArray {
    val buffer = ByteArray(size)
    var filled = 0
    while (filled < size) {
      val read = read(buffer, filled, size - filled)
      if (read < 0) break
      filled += read
    }
    return if (filled == size) buffer else buffer.copyOf(filled)
  }

  /** Each piece has its own IV: a random start, its place, and whether it is the last. */
  private fun pieceIv(
    prefix: ByteArray,
    index: Int,
    last: Boolean,
  ): ByteArray =
    ByteBuffer
      .allocate(IV_BYTES)
      .put(prefix)
      .putInt(index)
      .put(if (last) 1 else 0)
      .array()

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
