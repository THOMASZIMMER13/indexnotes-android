package fr.tzimmer.indexnotes.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R

/** "Partager le dossier": the address of the person, and whether they can change the notes. */
@Composable
fun ShareFolderDialog(
  folderName: String,
  onConfirm: (email: String, readOnly: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  var email by remember { mutableStateOf("") }
  var readOnly by remember { mutableStateOf(false) }
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { focus.requestFocus() }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.share_title, folderName)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
          value = email,
          onValueChange = { email = it },
          singleLine = true,
          label = { Text(stringResource(R.string.share_email)) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
          modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Column(modifier = Modifier.padding(top = 8.dp).selectableGroup()) {
          listOf(false to R.string.share_role_writer, true to R.string.share_role_reader).forEach { (value, label) ->
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier =
                Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .selectable(selected = readOnly == value, role = Role.RadioButton) { readOnly = value },
            ) {
              RadioButton(selected = readOnly == value, onClick = null)
              Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
            }
          }
        }
        Text(
          stringResource(R.string.share_role_detail),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
    },
    confirmButton = {
      TextButton(enabled = email.contains('@'), onClick = { onConfirm(email.trim(), readOnly) }) {
        Text(stringResource(R.string.action_share_folder))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
