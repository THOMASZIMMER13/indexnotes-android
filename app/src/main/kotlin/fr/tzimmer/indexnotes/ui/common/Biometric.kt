package fr.tzimmer.indexnotes.ui.common

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Demande l'empreinte, le visage ou le code du téléphone (la fenêtre d'Android, accessible avec
 * TalkBack). [onSuccess] une fois identifié ; [onFailure] si l'utilisateur annule, avec le message
 * d'Android ; [onNoScreenLock] si le téléphone n'a ni empreinte, ni visage, ni code : rien ne
 * pourrait alors ouvrir la note.
 */
fun authenticate(
  activity: FragmentActivity,
  title: String,
  onSuccess: () -> Unit,
  onFailure: (String) -> Unit,
  onNoScreenLock: () -> Unit,
) {
  if (activity.getSystemService(KeyguardManager::class.java).isDeviceSecure.not()) {
    onNoScreenLock()
    return
  }
  val prompt =
    BiometricPrompt(
      activity,
      ContextCompat.getMainExecutor(activity),
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

        override fun onAuthenticationError(
          errorCode: Int,
          errString: CharSequence,
        ) = onFailure(errString.toString())
      },
    )
  val info =
    BiometricPrompt.PromptInfo
      .Builder()
      .setTitle(title)
      .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
      .build()
  prompt.authenticate(info)
}

/** L'activité derrière un contexte de Compose (la fenêtre d'empreinte en a besoin). */
fun Context.findFragmentActivity(): FragmentActivity? =
  when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
  }
