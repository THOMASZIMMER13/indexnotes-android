package fr.tzimmer.indexnotes.data.crypto

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
  internal constructor(
    context: Context,
    private val box: SecretBox,
  ) {
    @Inject
    constructor(
      @ApplicationContext context: Context,
    ) : this(context, KeystoreBox("indexnotes_vault"))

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
      return runCatching { box.open(sealed) }.getOrNull()?.also { key = it }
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

    /** [code] is this phone's recovery code: it stands in for the fingerprint when the phone has no screen lock. */
    fun isRecoveryCode(code: String): Boolean = prefs.getString(KEY_WRAPPED, null)?.let { VaultCrypto.unwrap(it, code) } != null

    /** The recovery code, to show it again (after the fingerprint). */
    @Synchronized
    fun recoveryCode(): String? = prefs.getString(KEY_SEALED_CODE, null)?.let { runCatching { String(box.open(it)) }.getOrNull() }

    /** The wrapped key of this phone, to put back on a Drive where it is missing. */
    fun wrapped(): String? = prefs.getString(KEY_WRAPPED, null)

    /** Another Google account: its Drive has not received this phone's key. */
    fun forgetUpload() = prefs.edit { putBoolean(KEY_UPLOADED, false) }

    /** The wrapped key to put on Drive, while it is not there yet. */
    fun wrappedToUpload(): String? = prefs.getString(KEY_WRAPPED, null)?.takeIf { prefs.getBoolean(KEY_UPLOADED, false).not() }

    fun markUploaded() = prefs.edit { putBoolean(KEY_UPLOADED, true) }

    /**
     * The key file found on Drive. When this phone has no key, the recovery code is asked. When it
     * made its own without sending it yet, the one of Drive wins. A key already sent only gives
     * way when [unreadable]: Drive holds notes locked with the other one. Its recovery code is
     * then asked, and the locked notes here, readable all along, are sent again with it.
     */
    @Synchronized
    fun foundOnDrive(
      file: String,
      unreadable: Boolean = false,
    ) {
      val wrapped = Regex("\"wrapped\"\\s*:\\s*\"([^\"]+)\"").find(file)?.groupValues?.get(1) ?: return
      val mine = prefs.getString(KEY_WRAPPED, null)
      if (mine == wrapped) {
        markUploaded()
        return
      }
      if (mine != null && prefs.getBoolean(KEY_UPLOADED, false) && unreadable.not()) return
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
        putString(KEY_SEALED_KEY, box.seal(newKey))
        putString(KEY_SEALED_CODE, box.seal(code.toByteArray()))
        putString(KEY_WRAPPED, wrapped)
        putBoolean(KEY_UPLOADED, uploaded)
      }
      _status.value = VaultStatus.READY
    }

    private companion object {
      const val CODE_GROUP = 4
      const val KEY_SEALED_KEY = "sealed_key"
      const val KEY_SEALED_CODE = "sealed_code"
      const val KEY_WRAPPED = "wrapped"
      const val KEY_UPLOADED = "uploaded"
      const val KEY_REMOTE = "remote_wrapped"
    }
  }
