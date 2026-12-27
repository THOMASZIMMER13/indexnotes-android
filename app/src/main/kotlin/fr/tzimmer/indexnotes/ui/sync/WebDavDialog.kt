package fr.tzimmer.indexnotes.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R

/**
 * Signing in to a WebDAV server: address, name and password, tried before the dialog closes. What
 * goes wrong is said in it, and what was typed stays.
 */
@Composable
fun WebDavDialog(
  onConnect: (address: String, user: String, password: String, onDone: (String?) -> Unit) -> Unit,
  onDismiss: () -> Unit,
) {
  var address by remember { mutableStateOf("") }
  var user by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var shown by remember { mutableStateOf(false) }
  var trying by remember { mutableStateOf(false) }
  var failure by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.webdav_title)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.webdav_explain))
        OutlinedTextField(
          value = address,
          onValueChange = { address = it },
          singleLine = true,
          enabled = trying.not(),
          label = { Text(stringResource(R.string.webdav_address)) },
          supportingText = { Text(stringResource(R.string.webdav_address_example)) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
          modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
        OutlinedTextField(
          value = user,
          onValueChange = { user = it },
          singleLine = true,
          enabled = trying.not(),
          label = { Text(stringResource(R.string.webdav_user)) },
          keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          singleLine = true,
          enabled = trying.not(),
          label = { Text(stringResource(R.string.webdav_password)) },
          visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .toggleable(value = shown, role = Role.Checkbox) { shown = it },
        ) {
          Checkbox(checked = shown, onCheckedChange = null)
          Text(stringResource(R.string.backup_password_show), modifier = Modifier.padding(start = 12.dp))
        }
        Text(
          failure ?: if (trying) stringResource(R.string.webdav_trying) else "",
          color = if (failure == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
          modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = trying.not() && address.isNotBlank() && user.isNotBlank() && password.isNotEmpty(),
        onClick = {
          trying = true
          failure = null
          onConnect(address, user, password) { reason ->
            trying = false
            failure = reason
            if (reason == null) onDismiss()
          }
        },
      ) { Text(stringResource(R.string.webdav_sign_in)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
