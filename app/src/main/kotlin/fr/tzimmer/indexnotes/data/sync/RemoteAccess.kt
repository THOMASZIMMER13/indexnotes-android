package fr.tzimmer.indexnotes.data.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.crypto.KeystoreBox
import fr.tzimmer.indexnotes.data.crypto.SecretBox
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Where the notes are synced. */
enum class SyncProvider {
  GOOGLE_DRIVE,
  WEBDAV,
}

/** Ce que donne une demande d'accès à Google Drive. */
sealed interface AuthOutcome {
  /** Un jeton d'accès valide (Google le renouvelle lui-même à chaque demande). */
  data class Token(
    val value: String,
  ) : AuthOutcome

  /** L'utilisateur doit choisir son compte et autoriser l'accès : l'écran à lui montrer. */
  data class NeedsConsent(
    val intent: PendingIntent,
  ) : AuthOutcome

  data class Failed(
    val message: String,
  ) : AuthOutcome
}

/**
 * Signing in to Google Drive: in the Google version of the app only, the "libre" version does
 * without the Play services.
 */
interface GoogleAccess {
  val available: Boolean

  /** Un jeton si l'accès est déjà accordé, sinon l'écran de consentement à afficher. */
  suspend fun authorize(): AuthOutcome

  /** Oublie un jeton refusé par Drive (401), pour que la prochaine demande en obtienne un neuf. */
  suspend fun clearToken(token: String)

  /** Le résultat de l'écran de consentement. */
  fun fromConsent(data: Intent?): AuthOutcome
}

/** The WebDAV server of this phone; its password is kept encrypted by the Android Keystore. */
@Singleton
class WebDavSettings
  internal constructor(
    context: Context,
    private val box: SecretBox,
  ) {
    @Inject
    constructor(
      @ApplicationContext context: Context,
    ) : this(context, KeystoreBox("indexnotes_webdav"))

    private val prefs = context.getSharedPreferences("webdav", Context.MODE_PRIVATE)

    /** Null when there is none, or when its password can no longer be read. */
    var account: WebDavAccount?
      get() {
        val url = prefs.getString(KEY_URL, null) ?: return null
        val password = prefs.getString(KEY_PASSWORD, null)?.let { runCatching { String(box.open(it)) }.getOrNull() } ?: return null
        return WebDavAccount(url, prefs.getString(KEY_USER, null).orEmpty(), password)
      }
      set(value) =
        prefs.edit {
          if (value == null) {
            clear()
          } else {
            putString(KEY_URL, value.url)
            putString(KEY_USER, value.user)
            putString(KEY_PASSWORD, box.seal(value.password.toByteArray()))
          }
        }

    companion object {
      private const val KEY_URL = "url"
      private const val KEY_USER = "user"
      private const val KEY_PASSWORD = "sealed_password"

      /**
       * The address as typed made usable: "https://" added when left out. Null when it is not one,
       * or when it is not encrypted ("http://"): the password would travel readable.
       */
      fun cleanAddress(typed: String): String? {
        val trimmed = typed.trim()
        val full = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val url = full.toHttpUrlOrNull() ?: return null
        if (url.isHttps.not() || trimmed.isEmpty()) return null
        return url
          .newBuilder()
          .username("")
          .password("")
          .query(null)
          .fragment(null)
          .build()
          .toString()
          .trimEnd('/')
      }
    }
  }
