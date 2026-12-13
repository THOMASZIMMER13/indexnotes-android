package fr.tzimmer.indexnotes.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.local.NoteVersionEntity
import fr.tzimmer.indexnotes.ui.common.reminderText

/** The start of a version's text, on one line. */
private fun preview(version: NoteVersionEntity): String {
  val text = listOf(version.title, version.body).filter { it.isNotBlank() }.joinToString(" : ").replace(Regex("\\s+"), " ")
  return if (text.length <= PREVIEW) text else text.take(PREVIEW).trimEnd() + "…"
}

private const val PREVIEW = 100

/**
 * "Versions précédentes": each version read "Version du jeudi 12 décembre, 14:05, début du
 * texte", followed by its "Restaurer" button. Restoring is one tap, and can be undone.
 */
@Composable
fun VersionsDialog(
  versions: List<NoteVersionEntity>,
  onRestore: (NoteVersionEntity) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.versions_title)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        if (versions.isEmpty()) Text(stringResource(R.string.versions_none))
        versions.forEach { version ->
          val date = reminderText(context, version.savedAt)
          val label = stringResource(R.string.version_label, date)
          val restoreLabel = stringResource(R.string.version_restore_of, date)
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
              Text(label, style = MaterialTheme.typography.titleSmall)
              Text(preview(version), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(
              onClick = { onRestore(version) },
              modifier = Modifier.heightIn(min = MIN_TOUCH).semantics { contentDescription = restoreLabel },
            ) { Text(stringResource(R.string.version_restore)) }
          }
          HorizontalDivider()
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
  )
}

private val MIN_TOUCH =
  androidx.compose.ui.unit
    .Dp(48f)
