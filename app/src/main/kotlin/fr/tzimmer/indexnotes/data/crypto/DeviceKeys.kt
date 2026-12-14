package fr.tzimmer.indexnotes.data.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This phone's identity in encrypted shared folders: a random id and an X25519 key pair, made
 * once. The private key is kept encrypted by a key of the Android Keystore and never leaves the
 * phone; the public key is written in the shared folders this phone takes part in.
 */
@Singleton
class DeviceKeys
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("device_keys", Context.MODE_PRIVATE)
    private var pair: DeviceKeyPair? = null

    val deviceId: String
      @Synchronized get() =
        prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also { id -> prefs.edit { putString(KEY_DEVICE, id) } }

    @Synchronized
    fun keyPair(): DeviceKeyPair {
      pair?.let { return it }
      val stored =
        prefs.getString(KEY_PRIVATE, null)?.let { sealed ->
          val publicKey = prefs.getString(KEY_PUBLIC, null)?.let { Base64.getDecoder().decode(it) }
          runCatching { open(sealed) }.getOrNull()?.let { privateKey -> publicKey?.let { DeviceKeyPair(privateKey, it) } }
        }
      val result =
        stored ?: SharedCrypto.newKeyPair().also { made ->
          prefs.edit {
            putString(KEY_PRIVATE, seal(made.privateKey))
            putString(KEY_PUBLIC, Base64.getEncoder().encodeToString(made.publicKey))
          }
        }
      pair = result
      return result
    }

    private fun keystoreKey(): SecretKey {
      val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
      (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
      val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
      generator.init(
        KeyGenParameterSpec
          .Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(SharedCrypto.KEY_BYTES * 8)
          .build(),
      )
      return generator.generateKey()
    }

    private fun seal(bytes: ByteArray): String {
      val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
      val encoder = Base64.getEncoder()
      return encoder.encodeToString(cipher.iv) + "." + encoder.encodeToString(cipher.doFinal(bytes))
    }

    private fun open(sealed: String): ByteArray {
      val (iv, data) = sealed.split('.').map { Base64.getDecoder().decode(it) }
      val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(TAG_BITS, iv)) }
      return cipher.doFinal(data)
    }

    private companion object {
      const val KEYSTORE = "AndroidKeyStore"
      const val ALIAS = "indexnotes_device"
      const val TRANSFORMATION = "AES/GCM/NoPadding"
      const val TAG_BITS = 128
      const val KEY_DEVICE = "device_id"
      const val KEY_PRIVATE = "private_key"
      const val KEY_PUBLIC = "public_key"
    }
  }
