package fr.tzimmer.indexnotes.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.sync.DrivePermission

/** The name to say for a person with access: their name, else their address. */
@Composable
fun personName(person: DrivePermission): String =
  person.displayName?.takeIf { it.isNotBlank() }
    ?: person.emailAddress?.takeIf { it.isNotBlank() }
    ?: stringResource(R.string.access_anyone)

@Composable
private fun roleLabel(role: String?): String =
  stringResource(
    when (role) {
      "reader" -> R.string.role_reader
      "commenter" -> R.string.role_commenter
      else -> R.string.role_writer
    },
  )

/**
 * "Gérer les accès": the people who can open a shared folder, each read as one element
 * ("Camille, camille@example.com, peut modifier") followed by its "Retirer l'accès" button.
 */
@Composable
fun AccessDialog(
  folderName: String,
  load: (onDone: (List<DrivePermission>?, String?) -> Unit) -> Unit,
  onRemove: (DrivePermission) -> Unit,
  onDismiss: () -> Unit,
  onEncrypt: (() -> Unit)? = null,
  sealed: Boolean = false,
) {
  var people by remember { mutableStateOf<List<DrivePermission>?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(Unit) {
    load { list, failure ->
      people = list
      error = failure
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.access_title, folderName)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        val list = people
        val status =
          when {
            error != null -> stringResource(R.string.access_failed, error.orEmpty())
            list == null -> stringResource(R.string.access_loading)
            list.isEmpty() -> stringResource(R.string.access_none)
            else -> pluralStringResource(R.plurals.access_count, list.size, list.size)
          }
        Text(status, modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
        list?.forEach { person ->
          val name = personName(person)
          val details = listOfNotNull(person.emailAddress?.takeIf { it != name }, roleLabel(person.role)).joinToString(", ")
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
              Text(name, style = MaterialTheme.typography.titleSmall)
              Text(details, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val removeLabel = stringResource(R.string.access_remove_of, name)
            TextButton(
              onClick = { onRemove(person) },
              modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = removeLabel },
            ) { Text(stringResource(R.string.access_remove)) }
          }
          HorizontalDivider()
        }
        Text(
          stringResource(if (sealed) R.string.share_is_encrypted else R.string.share_is_plain),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 12.dp),
        )
        if (onEncrypt != null) {
          TextButton(onClick = onEncrypt, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.share_encrypt), modifier = Modifier.fillMaxWidth())
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
  )
}
