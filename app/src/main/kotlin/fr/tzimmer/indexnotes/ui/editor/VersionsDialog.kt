package fr.tzimmer.indexnotes.ui.editor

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.local.NoteVersionEntity
import fr.tzimmer.indexnotes.domain.DiffKind
import fr.tzimmer.indexnotes.domain.DiffLine
import fr.tzimmer.indexnotes.domain.lineDiff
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
  currentTitle: String,
  currentBody: String,
  onRestore: (NoteVersionEntity) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var comparing by remember { mutableStateOf<NoteVersionEntity?>(null) }
  comparing?.let { version ->
    CompareDialog(
      date = reminderText(context, version.savedAt),
      oldTitle = version.title,
      newTitle = currentTitle,
      lines = lineDiff(version.body, currentBody),
      onBack = { comparing = null },
    )
    return
  }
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
          val compareLabel = stringResource(R.string.version_compare_of, date)
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
              Text(label, style = MaterialTheme.typography.titleSmall)
              Text(preview(version), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(
              onClick = { comparing = version },
              modifier = Modifier.heightIn(min = MIN_TOUCH).semantics { contentDescription = compareLabel },
            ) { Text(stringResource(R.string.version_compare)) }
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

/**
 * What changed since a version: only the lines added or removed, each read "Ajouté : …" or
 * "Supprimé : …", after a summary of the counts.
 */
@Composable
private fun CompareDialog(
  date: String,
  oldTitle: String,
  newTitle: String,
  lines: List<DiffLine>,
  onBack: () -> Unit,
) {
  val added = lines.count { it.kind == DiffKind.ADDED }
  val removed = lines.count { it.kind == DiffKind.REMOVED }
  val addedWord = stringResource(R.string.diff_added)
  val removedWord = stringResource(R.string.diff_removed)
  val emptyLine = stringResource(R.string.diff_empty_line)
  AlertDialog(
    onDismissRequest = onBack,
    title = { Text(stringResource(R.string.version_compare_title, date)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.diff_summary, added, removed))
        if (oldTitle != newTitle) {
          Text(
            stringResource(R.string.diff_title_changed, oldTitle, newTitle),
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        lines.filter { it.kind != DiffKind.SAME }.forEach { line ->
          val word = if (line.kind == DiffKind.ADDED) addedWord else removedWord
          val text = line.text.ifBlank { emptyLine }
          Text(
            (if (line.kind == DiffKind.ADDED) "+ " else "\u2212 ") + text,
            color = if (line.kind == DiffKind.ADDED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = "$word : $text" },
          )
        }
      }
    },
    confirmButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.back)) } },
  )
}
