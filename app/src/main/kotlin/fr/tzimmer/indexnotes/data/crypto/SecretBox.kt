package fr.tzimmer.indexnotes.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the small secrets kept in the preferences (keys, recovery code). */
interface SecretBox {
  fun seal(bytes: ByteArray): String

  /** The secret back; throws when it was sealed by another phone or changed. */
  fun open(sealed: String): ByteArray
}

/**
 * Secrets sealed by a key of the Android Keystore named [alias] (AES-256-GCM), which never leaves
 * the phone's secure hardware: "iv.ciphertext" in Base64.
 */
class KeystoreBox(
  private val alias: String,
) : SecretBox {
  override fun seal(bytes: ByteArray): String {
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    val encoder = Base64.getEncoder()
    return encoder.encodeToString(cipher.iv) + "." + encoder.encodeToString(cipher.doFinal(bytes))
  }

  override fun open(sealed: String): ByteArray {
    val (iv, data) = sealed.split('.').map { Base64.getDecoder().decode(it) }
    val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv)) }
    return cipher.doFinal(data)
  }

  private fun key(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
      KeyGenParameterSpec
        .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(KEY_BITS)
        .build(),
    )
    return generator.generateKey()
  }

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val TAG_BITS = 128
    const val KEY_BITS = 256
  }
}
