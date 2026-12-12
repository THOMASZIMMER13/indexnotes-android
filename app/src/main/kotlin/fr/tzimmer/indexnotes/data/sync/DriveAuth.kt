package fr.tzimmer.indexnotes.data.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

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
 * L'accès à Google Drive par l'API d'autorisation de Google (AuthorizationClient), limité à
 * `drive.file` : les seuls fichiers créés par IndexNotes. L'app ne voit jamais de mot de passe.
 */
@Singleton
class DriveAuth
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
  ) {
    private val client = Identity.getAuthorizationClient(context)
    private val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE))).build()

    /** Un jeton si l'accès est déjà accordé, sinon l'écran de consentement à afficher. */
    suspend fun authorize(): AuthOutcome =
      suspendCancellableCoroutine { continuation ->
        client
          .authorize(request)
          .addOnSuccessListener { result ->
            val outcome =
              when {
                result.hasResolution() -> result.pendingIntent?.let { AuthOutcome.NeedsConsent(it) }
                else -> result.accessToken?.let { AuthOutcome.Token(it) }
              } ?: AuthOutcome.Failed("No access token")
            continuation.resume(outcome)
          }.addOnFailureListener { error -> continuation.resume(AuthOutcome.Failed(error.message ?: error.javaClass.simpleName)) }
      }

    /**
     * Oublie un jeton refusé par Drive (401), pour que la prochaine demande en obtienne un neuf
     * plutôt que la même copie gardée en cache par les services Google.
     */
    @Suppress("DEPRECATION")
    suspend fun clearToken(token: String) {
      withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context, token) } }
    }

    /** Le résultat de l'écran de consentement. */
    fun fromConsent(data: Intent?): AuthOutcome =
      try {
        client.getAuthorizationResultFromIntent(data).accessToken?.let { AuthOutcome.Token(it) }
          ?: AuthOutcome.Failed("No access token")
      } catch (error: ApiException) {
        AuthOutcome.Failed(error.message ?: "Authorization refused")
      }

    companion object {
      const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    }
  }
