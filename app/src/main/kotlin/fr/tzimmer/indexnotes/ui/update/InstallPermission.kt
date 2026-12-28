package fr.tzimmer.indexnotes.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer

/**
 * Runs what it is given once Android lets this app install others: at once if it already does,
 * otherwise after explaining it and opening the right screen of Android.
 */
@Composable
fun rememberInstallPermission(mayInstall: () -> Boolean): (() -> Unit) -> Unit {
  val context = LocalContext.current
  val resources = LocalResources.current
  val announce = rememberAnnouncer()
  var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
  val allow =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      // this screen gives no answer: the permission itself says it
      val next = waiting
      waiting = null
      if (mayInstall()) next?.invoke() else announce(resources.getString(R.string.update_not_allowed))
    }

  if (waiting != null) {
    AlertDialog(
      onDismissRequest = { waiting = null },
      title = { Text(stringResource(R.string.update_allow_title)) },
      text = { Text(stringResource(R.string.update_allow_text), modifier = Modifier.verticalScroll(rememberScrollState())) },
      confirmButton = {
        TextButton(
          onClick = {
            allow.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
          },
        ) { Text(stringResource(R.string.update_allow_open)) }
      },
      dismissButton = { TextButton(onClick = { waiting = null }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }
  return { next -> if (mayInstall()) next() else waiting = next }
}
