package fr.tzimmer.indexnotes.data.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Where the encryption of locked notes stands on this phone. */
enum class VaultStatus {
  // never set up: locked notes stay on this phone
  NONE,

  // ready: locked notes go to Drive encrypted
  READY,

  // set up on another device: the recovery code is needed here
  NEEDS_CODE,
}

/**
 * The vault key on this phone. It is kept encrypted by a key of the Android Keystore, which
 * never leaves the phone's secure hardware; the recovery code too, to show it again after the
 * fingerprint. Drive only receives the vault key wrapped by the recovery code.
 */
@Singleton
class NoteVault
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
    private var key: ByteArray? = null

    private val _status = MutableStateFlow(initialStatus())
    val status: StateFlow<VaultStatus> = _status.asStateFlow()

    private val _waiting = MutableStateFlow(0)

    /** Locked notes the last sync could not send: no key on this phone yet. */
    val waiting: StateFlow<Int> = _waiting.asStateFlow()

    private fun initialStatus() =
      when {
        prefs.contains(KEY_SEALED_KEY) -> VaultStatus.READY
        prefs.contains(KEY_REMOTE) -> VaultStatus.NEEDS_CODE
        else -> VaultStatus.NONE
      }

    @Synchronized
    fun hasKey(): Boolean = currentKey() != null

    @Synchronized
    private fun currentKey(): ByteArray? {
      key?.let { return it }
      val sealed = prefs.getString(KEY_SEALED_KEY, null) ?: return null
      return runCatching { open(sealed) }.getOrNull()?.also { key = it }
    }

    /** Sets up the encryption: a new vault key and its recovery code, returned to be noted. */
    @Synchronized
    fun create(): String {
      val newKey = VaultCrypto.newKey()
      val code = VaultCrypto.newCode()
      save(newKey, code, VaultCrypto.wrap(newKey, code), uploaded = false)
      return code
    }

    /** On another device: the recovery code opens the vault key found on Drive. */
    @Synchronized
    fun unlock(code: String): Boolean {
      val wrapped = prefs.getString(KEY_REMOTE, null) ?: return false
      val found = VaultCrypto.unwrap(wrapped, code) ?: return false
      save(found, VaultCrypto.normalizeCode(code).chunked(CODE_GROUP).joinToString("-"), wrapped, uploaded = true)
      prefs.edit { remove(KEY_REMOTE) }
      return true
    }

    /** The recovery code, to show it again (after the fingerprint). */
    @Synchronized
    fun recoveryCode(): String? = prefs.getString(KEY_SEALED_CODE, null)?.let { runCatching { String(open(it)) }.getOrNull() }

    /** The wrapped key to put on Drive, while it is not there yet. */
    fun wrappedToUpload(): String? = prefs.getString(KEY_WRAPPED, null)?.takeIf { prefs.getBoolean(KEY_UPLOADED, false).not() }

    fun markUploaded() = prefs.edit { putBoolean(KEY_UPLOADED, true) }

    /**
     * The key file found on Drive. When this phone has no key, the recovery code is asked. When
     * it made its own key at the same moment, without sending it yet, the one of Drive wins.
     */
    @Synchronized
    fun foundOnDrive(file: String) {
      val wrapped = Regex("\"wrapped\"\\s*:\\s*\"([^\"]+)\"").find(file)?.groupValues?.get(1) ?: return
      val mine = prefs.getString(KEY_WRAPPED, null)
      if (mine == wrapped) return
      if (mine != null && prefs.getBoolean(KEY_UPLOADED, false)) return
      key = null
      prefs.edit {
        remove(KEY_SEALED_KEY)
        remove(KEY_SEALED_CODE)
        remove(KEY_WRAPPED)
        putString(KEY_REMOTE, wrapped)
      }
      _status.value = VaultStatus.NEEDS_CODE
    }

    fun encrypt(
      noteId: String,
      text: String,
    ): String = VaultCrypto.encrypt(checkNotNull(currentKey()), noteId, text)

    /** The text of a note received from Drive; null without the right key. */
    fun decrypt(
      noteId: String,
      sealed: String,
    ): String? = currentKey()?.let { VaultCrypto.decrypt(it, noteId, sealed) }

    fun setWaiting(count: Int) {
      _waiting.value = count
    }

    private fun save(
      newKey: ByteArray,
      code: String,
      wrapped: String,
      uploaded: Boolean,
    ) {
      key = newKey
      prefs.edit {
        putString(KEY_SEALED_KEY, seal(newKey))
        putString(KEY_SEALED_CODE, seal(code.toByteArray()))
        putString(KEY_WRAPPED, wrapped)
        putBoolean(KEY_UPLOADED, uploaded)
      }
      _status.value = VaultStatus.READY
    }

    // --- the Android Keystore key that protects what is stored here

    private fun keystoreKey(): SecretKey {
      val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
      (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
      val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
      generator.init(
        KeyGenParameterSpec
          .Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(VaultCrypto.KEY_BYTES * 8)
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
      const val ALIAS = "indexnotes_vault"
      const val TRANSFORMATION = "AES/GCM/NoPadding"
      const val TAG_BITS = 128
      const val CODE_GROUP = 4
      const val KEY_SEALED_KEY = "sealed_key"
      const val KEY_SEALED_CODE = "sealed_code"
      const val KEY_WRAPPED = "wrapped"
      const val KEY_UPLOADED = "uploaded"
      const val KEY_REMOTE = "remote_wrapped"
    }
  }
