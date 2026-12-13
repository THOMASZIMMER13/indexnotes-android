package fr.tzimmer.indexnotes.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.excerpt
import fr.tzimmer.indexnotes.domain.noteSpeech

/**
 * Une note dans une liste : un seul élément pour TalkBack, lu « Titre, modifiée il y a 5
 * minutes, début du texte » (« épinglée » en plus si besoin) ; ses autres actions (épingler,
 * déplacer, supprimer…) sont dans le menu d'actions.
 */
@Composable
fun NoteRow(
  note: Note,
  onOpen: () -> Unit,
  actions: List<CustomAccessibilityAction> = emptyList(),
  match: String? = null,
) {
  val title = displayTitle(note, stringResource(R.string.untitled_note))
  val found = match?.let { stringResource(R.string.search_found, it) }
  val preview = found ?: excerpt(note)
  val date = relativeDate(note.updatedAt, LocalNow.current)
  val pinnedLabel = stringResource(R.string.pinned)
  val lockedLabel = stringResource(R.string.locked)
  val openLabel = stringResource(R.string.action_open)
  val context = LocalContext.current
  val reminder = note.reminderAt?.let { stringResource(R.string.reminder_short, reminderText(context, it)) }
  val modified = stringResource(R.string.note_modified, date)
  val description =
    noteSpeech(
      title = title,
      modified = modified,
      preview = excerpt(note),
      found = found,
      marks = listOfNotNull(pinnedLabel.takeIf { note.pinned }, lockedLabel.takeIf { note.locked }, reminder),
      verbosity = LocalAccess.current.verbosity,
    )

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .clickable(onClick = onOpen)
        .semantics(mergeDescendants = true) {
          role = Role.Button
          contentDescription = description
          onClick(label = openLabel) {
            onOpen()
            true
          }
          if (actions.isNotEmpty()) customActions = actions
        }.padding(horizontal = 16.dp, vertical = 12.dp),
  ) {
    Text(
      text = (if (note.pinned) "📌 " else "") + (if (note.locked) "🔒 " else "") + title,
      style = MaterialTheme.typography.titleMedium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = listOfNotNull(date, reminder, preview.ifEmpty { null }).joinToString(" · "),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
  HorizontalDivider()
}
