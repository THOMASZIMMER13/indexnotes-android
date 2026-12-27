package fr.tzimmer.indexnotes.data.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A device's key pair for shared folders: X25519, 32 bytes each. */
class DeviceKeyPair(
  val privateKey: ByteArray,
  val publicKey: ByteArray,
)

/**
 * The encryption of a shared folder. Its content is sealed with a "folder key" (AES-256-GCM,
 * bound to the folder id). The folder key is given to each device of each participant wrapped
 * for that device's public key: an ephemeral X25519 exchange, the secret stretched by
 * HKDF-SHA256 (the two public keys in the info), then AES-256-GCM. Only the devices holding the
 * private keys can open it; Google only stores encrypted bytes.
 */
object SharedCrypto {
  const val KEY_BYTES = 32
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private const val WRAP = "x1."
  private const val SEAL = "s1."
  private val INFO = "IndexNotes shared folder key v1".toByteArray()

  private val random = SecureRandom()
  private val b64 = Base64.getEncoder()
  private val unb64 = Base64.getDecoder()

  fun newKeyPair(): DeviceKeyPair {
    val secret = X25519PrivateKeyParameters(random)
    return DeviceKeyPair(secret.encoded, secret.generatePublicKey().encoded)
  }

  fun newFolderKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

  fun encode(bytes: ByteArray): String = b64.encodeToString(bytes)

  fun decode(text: String): ByteArray? = runCatching { unb64.decode(text) }.getOrNull()

  /** The folder key, wrapped for the device whose public key is [recipient]; null when that key is not a valid one. */
  fun wrapFor(
    recipient: ByteArray,
    folderKey: ByteArray,
  ): String? {
    val ephemeral = X25519PrivateKeyParameters(random)
    val ephemeralPublic = ephemeral.generatePublicKey().encoded
    val shared = ByteArray(KEY_BYTES)
    try {
      ephemeral.generateSecret(X25519PublicKeyParameters(recipient, 0), shared, 0)
    } catch (error: IllegalStateException) {
      return null
    } catch (error: IllegalArgumentException) {
      return null
    }
    val key = stretch(shared, ephemeralPublic, recipient)
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val sealed = gcm(Cipher.ENCRYPT_MODE, key, iv).doFinal(folderKey)
    return WRAP + listOf(ephemeralPublic, iv, sealed).joinToString(".") { b64.encodeToString(it) }
  }

  /** The folder key, or null when it was not wrapped for this device or was changed. */
  fun unwrap(
    pair: DeviceKeyPair,
    wrapped: String,
  ): ByteArray? =
    try {
      require(wrapped.startsWith(WRAP))
      val (ephemeralPublic, iv, sealed) = wrapped.removePrefix(WRAP).split('.').map { unb64.decode(it) }
      val shared = ByteArray(KEY_BYTES)
      X25519PrivateKeyParameters(pair.privateKey, 0).generateSecret(X25519PublicKeyParameters(ephemeralPublic, 0), shared, 0)
      gcm(Cipher.DECRYPT_MODE, stretch(shared, ephemeralPublic, pair.publicKey), iv).doFinal(sealed)
    } catch (error: GeneralSecurityException) {
      null
    } catch (error: IllegalArgumentException) {
      null
    } catch (error: IndexOutOfBoundsException) {
      null
    } catch (error: IllegalStateException) {
      null
    }

  /** The content of the folder [folderId], sealed with its key. */
  fun seal(
    folderKey: ByteArray,
    folderId: String,
    text: String,
  ): String {
    val iv = ByteArray(IV_BYTES).also(random::nextBytes)
    val cipher = gcm(Cipher.ENCRYPT_MODE, folderKey, iv)
    cipher.updateAAD(folderId.toByteArray())
    return SEAL + b64.encodeToString(iv) + "." + b64.encodeToString(cipher.doFinal(text.toByteArray()))
  }

  fun open(
    folderKey: ByteArray,
    folderId: String,
    sealed: String,
  ): String? =
    try {
      require(sealed.startsWith(SEAL))
      val (iv, data) = sealed.removePrefix(SEAL).split('.').map { unb64.decode(it) }
      val cipher = gcm(Cipher.DECRYPT_MODE, folderKey, iv)
      cipher.updateAAD(folderId.toByteArray())
      String(cipher.doFinal(data))
    } catch (error: GeneralSecurityException) {
      null
    } catch (error: IllegalArgumentException) {
      null
    } catch (error: IndexOutOfBoundsException) {
      null
    }

  private fun stretch(
    shared: ByteArray,
    ephemeralPublic: ByteArray,
    recipient: ByteArray,
  ): ByteArray {
    val generator = HKDFBytesGenerator(SHA256Digest())
    generator.init(HKDFParameters(shared, null, INFO + ephemeralPublic + recipient))
    return ByteArray(KEY_BYTES).also { generator.generateBytes(it, 0, it.size) }
  }

  private fun gcm(
    mode: Int,
    key: ByteArray,
    iv: ByteArray,
  ): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv)) }
}
