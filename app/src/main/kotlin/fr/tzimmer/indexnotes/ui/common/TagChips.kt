package fr.tzimmer.indexnotes.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.TagCount
import fr.tzimmer.indexnotes.domain.tagFromInput

/**
 * The tags as filters: each one read "Étiquette courses, 4 notes, non sélectionnée"; a tap
 * selects it (only its notes are shown), a second tap removes the filter.
 */
@Composable
fun TagChips(
  tags: List<TagCount>,
  selected: String?,
  onToggle: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val on = stringResource(R.string.tag_selected)
  val off = stringResource(R.string.tag_not_selected)
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
  ) {
    tags.forEach { tag ->
      val isSelected = tag.name == selected
      val count = pluralStringResource(R.plurals.note_count, tag.count, tag.count)
      val description = stringResource(R.string.tag_a11y, tag.name, count)
      FilterChip(
        selected = isSelected,
        onClick = { onToggle(tag.name) },
        label = { Text("#${tag.name} (${tag.count})") },
        modifier =
          Modifier.heightIn(min = 48.dp).semantics {
            contentDescription = description
            stateDescription = if (isSelected) on else off
          },
      )
    }
  }
}

/** "Ajouter une étiquette" in the editor: an existing tag in one tap, or a new name. */
@Composable
fun TagPickerDialog(
  tags: List<TagCount>,
  onPick: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var input by remember { mutableStateOf("") }
  val typed = tagFromInput(input)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.action_add_tag)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        OutlinedTextField(
          value = input,
          onValueChange = { input = it },
          singleLine = true,
          label = { Text(stringResource(R.string.tag_new_label)) },
          modifier = Modifier.fillMaxWidth(),
        )
        if (tags.isNotEmpty()) {
          Text(
            stringResource(R.string.tags_existing),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
          )
          tags.forEach { tag ->
            val count = pluralStringResource(R.plurals.note_count, tag.count, tag.count)
            TextButton(onClick = { onPick(tag.name) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
              Text(stringResource(R.string.tag_label, tag.name, count), modifier = Modifier.fillMaxWidth())
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(enabled = typed != null, onClick = { typed?.let(onPick) }) { Text(stringResource(R.string.action_add)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
