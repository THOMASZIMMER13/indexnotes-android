package fr.tzimmer.indexnotes.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.backlinks
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.noteLinks
import fr.tzimmer.indexnotes.domain.rankByLabel
import fr.tzimmer.indexnotes.domain.resolveLink

/**
 * Below the text: "Liens" (the notes this one points to with "[[Titre]]", each a button that
 * opens it, or creates it when it does not exist yet) and "Mentionnée dans" (the notes pointing
 * here). Both are headings, for TalkBack's heading navigation.
 */
@Composable
fun NoteLinksSection(
  current: Note,
  notes: List<Note>,
  onOpen: (String) -> Unit,
  onCreate: (String) -> Unit,
) {
  val untitled = stringResource(R.string.untitled_note)
  val links = noteLinks(current.body)
  val mentions = backlinks(current, notes, untitled)
  if (links.isEmpty() && mentions.isEmpty()) return

  if (links.isNotEmpty()) {
    Text(
      stringResource(R.string.links_header),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
    links.forEach { link ->
      val target = resolveLink(link, notes, untitled)?.takeIf { it.id != current.id }
      TextButton(
        onClick = { if (target != null) onOpen(target.id) else onCreate(link) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      ) {
        Text(
          if (target != null) stringResource(R.string.link_open, link) else stringResource(R.string.link_create, link),
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
  if (mentions.isNotEmpty()) {
    Text(
      pluralStringResource(R.plurals.backlinks_header, mentions.size, mentions.size),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
    mentions.forEach { note ->
      TextButton(onClick = { onOpen(note.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(displayTitle(note, untitled), modifier = Modifier.fillMaxWidth())
      }
    }
  }
}

/** "Insérer un lien": type a few letters of a title, pick the note; "[[Titre]]" goes at the cursor. */
@Composable
fun LinkPickerDialog(
  currentId: String,
  notes: List<Note>,
  onPick: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val untitled = stringResource(R.string.untitled_note)
  var query by remember { mutableStateOf("") }
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { focus.requestFocus() }
  val candidates = notes.filter { it.id != currentId && it.deletedAt == null }.sortedByDescending { it.updatedAt }
  val shown = rankByLabel(candidates, query) { displayTitle(it, untitled) }.take(MAX_SHOWN)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.link_insert)) },
    text = {
      Column {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          singleLine = true,
          label = { Text(stringResource(R.string.link_search)) },
          modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Text(
          pluralStringResource(R.plurals.share_in_targets, shown.size, shown.size),
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          // a title that no note has yet: the link is inserted, the note can be created from it
          if (query.isNotBlank() && shown.none { displayTitle(it, untitled).equals(query.trim(), ignoreCase = true) }) {
            TextButton(onClick = { onPick(query.trim()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
              Text(stringResource(R.string.link_new_title, query.trim()), modifier = Modifier.fillMaxWidth())
            }
          }
          shown.forEach { note ->
            val name = displayTitle(note, untitled)
            TextButton(onClick = { onPick(name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
              Text(name, modifier = Modifier.fillMaxWidth())
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

private const val MAX_SHOWN = 30
