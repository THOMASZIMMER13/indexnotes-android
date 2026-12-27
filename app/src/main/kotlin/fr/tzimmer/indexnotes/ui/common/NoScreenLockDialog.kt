package fr.tzimmer.indexnotes.ui.common

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import fr.tzimmer.indexnotes.R

/**
 * The phone has no screen lock any more: a locked note opens after one is set in Android's
 * settings, or with the recovery code ([onUseCode], null when there is none).
 */
@Composable
fun NoScreenLockDialog(
  onUseCode: (() -> Unit)?,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.no_screen_lock_title)) },
    text = { Text(stringResource(if (onUseCode == null) R.string.no_screen_lock_text else R.string.no_screen_lock_text_code)) },
    confirmButton = {
      TextButton(
        onClick = {
          onDismiss()
          try {
            context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
          } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS))
          }
        },
      ) { Text(stringResource(R.string.no_screen_lock_settings)) }
    },
    dismissButton = {
      Row {
        if (onUseCode != null) TextButton(onClick = onUseCode) { Text(stringResource(R.string.no_screen_lock_use_code)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
      }
    },
  )
}
