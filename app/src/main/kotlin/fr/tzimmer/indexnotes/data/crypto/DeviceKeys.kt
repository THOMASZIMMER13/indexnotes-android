package fr.tzimmer.indexnotes.data.crypto

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This phone's identity in encrypted shared folders: a random id and an X25519 key pair, made
 * once. The private key is kept encrypted by a key of the Android Keystore and never leaves the
 * phone; the public key is written in the shared folders this phone takes part in.
 */
@Singleton
class DeviceKeys
  internal constructor(
    context: Context,
    private val box: SecretBox,
  ) {
    @Inject
    constructor(
      @ApplicationContext context: Context,
    ) : this(context, KeystoreBox("indexnotes_device"))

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
          runCatching { box.open(sealed) }.getOrNull()?.let { privateKey -> publicKey?.let { DeviceKeyPair(privateKey, it) } }
        }
      val result =
        stored ?: SharedCrypto.newKeyPair().also { made ->
          prefs.edit {
            putString(KEY_PRIVATE, box.seal(made.privateKey))
            putString(KEY_PUBLIC, Base64.getEncoder().encodeToString(made.publicKey))
          }
        }
      pair = result
      return result
    }

    private companion object {
      const val KEY_DEVICE = "device_id"
      const val KEY_PRIVATE = "private_key"
      const val KEY_PUBLIC = "public_key"
    }
  }
