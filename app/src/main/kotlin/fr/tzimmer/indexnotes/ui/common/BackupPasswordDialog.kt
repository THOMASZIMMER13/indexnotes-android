package fr.tzimmer.indexnotes.ui.common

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R

/** The shortest password accepted for an encrypted backup. */
const val MIN_BACKUP_PASSWORD = 8

/**
 * The password of a backup. To write one ([forExport]): typed twice, or left empty for a backup
 * that is not encrypted. To read one: typed once. "Afficher le mot de passe" lets TalkBack read it.
 */
@Composable
fun BackupPasswordDialog(
  forExport: Boolean,
  wrongBefore: Boolean,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var password by remember { mutableStateOf("") }
  var again by remember { mutableStateOf("") }
  var shown by remember { mutableStateOf(false) }
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { focus.requestFocus() }
  val transformation = if (shown) VisualTransformation.None else PasswordVisualTransformation()
  val tooShort = password.isNotEmpty() && password.length < MIN_BACKUP_PASSWORD
  val mismatch = forExport && password.isNotEmpty() && again.isNotEmpty() && again != password
  val valid =
    if (forExport) password.length >= MIN_BACKUP_PASSWORD && again == password else password.isNotEmpty()

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(if (forExport) R.string.backup_password_title else R.string.backup_password_open_title)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(stringResource(if (forExport) R.string.backup_password_explain else R.string.backup_password_open_explain))
        if (wrongBefore) {
          Text(
            stringResource(R.string.backup_password_wrong),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          singleLine = true,
          label = { Text(stringResource(R.string.backup_password)) },
          visualTransformation = transformation,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          isError = forExport && tooShort,
          supportingText =
            if (forExport) {
              { Text(stringResource(R.string.backup_password_short, MIN_BACKUP_PASSWORD)) }
            } else {
              null
            },
          modifier = Modifier.fillMaxWidth().padding(top = 12.dp).focusRequester(focus),
        )
        if (forExport) {
          OutlinedTextField(
            value = again,
            onValueChange = { again = it },
            singleLine = true,
            label = { Text(stringResource(R.string.backup_password_again)) },
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = mismatch,
            supportingText = if (mismatch) ({ Text(stringResource(R.string.backup_password_mismatch)) }) else null,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
          )
        }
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
      }
    },
    confirmButton = {
      TextButton(enabled = valid, onClick = { onConfirm(password) }) {
        Text(stringResource(if (forExport) R.string.backup_encrypt else R.string.backup_open))
      }
    },
    dismissButton = {
      Row {
        if (forExport) TextButton(onClick = { onConfirm("") }) { Text(stringResource(R.string.backup_plain)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
      }
    },
  )
}
