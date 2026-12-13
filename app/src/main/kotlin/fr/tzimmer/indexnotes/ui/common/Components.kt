package fr.tzimmer.indexnotes.ui.common

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.FolderNode

/**
 * L'heure courante, rafraîchie chaque minute à la racine de l'app : les dates relatives
 * (« il y a 5 minutes ») restent justes tant qu'une liste reste affichée.
 */
val LocalNow = compositionLocalOf { System.currentTimeMillis() }

/** « il y a 5 minutes », « hier »… : une date lisible et parlante. */
fun relativeDate(
  timestamp: Long,
  now: Long = System.currentTimeMillis(),
): String =
  DateUtils
    .getRelativeTimeSpanString(timestamp, now, DateUtils.MINUTE_IN_MILLIS)
    .toString()

/** Un titre de section, annoncé comme titre par TalkBack (navigation par titres). */
@Composable
fun SectionHeader(
  text: String,
  modifier: Modifier = Modifier,
) {
  Text(
    text = text,
    style = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.primary,
    modifier =
      modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)
        .semantics { heading() },
  )
}

/**
 * La barre du bas, toujours présente : le champ de recherche (filtrage en direct, bouton
 * pour l'effacer) et le bouton « Nouvelle note ». Lue après le contenu de l'écran.
 */
@Composable
fun BottomSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  onNewNote: () -> Unit,
  filtersActive: Boolean = false,
  onFilters: (() -> Unit)? = null,
) {
  Surface(tonalElevation = 3.dp, modifier = Modifier.semantics { traversalIndex = 1f }) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier =
        Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        label = { Text(stringResource(R.string.search_label)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }) {
              Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.search_clear))
            }
          }
        },
        modifier = Modifier.weight(1f),
      )
      if (onFilters != null) {
        IconButton(onClick = onFilters) {
          Icon(
            Icons.Filled.FilterList,
            contentDescription = stringResource(if (filtersActive) R.string.search_filters_active else R.string.search_filters),
            tint = if (filtersActive) MaterialTheme.colorScheme.primary else LocalContentColor.current,
          )
        }
      }
      FilledIconButton(onClick = onNewNote, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.action_new_note))
      }
    }
  }
}

/** Saisie d'un nom (nouveau dossier, renommage) ; le champ prend le focus à l'ouverture. */
@Composable
fun TextInputDialog(
  title: String,
  label: String,
  initial: String,
  confirmLabel: String,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
  val focus = remember { FocusRequester() }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
      )
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(value.text) }, enabled = value.text.isNotBlank()) { Text(confirmLabel) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )

  LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Une confirmation avant une action destructive. */
@Composable
fun ConfirmDialog(
  title: String,
  text: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

/**
 * Le choix d'un dossier (déplacer une note ou un dossier) : « Aucun dossier », puis
 * l'arborescence ; le niveau de chaque sous-dossier est lu, le choix actuel est « sélectionné ».
 */
@Composable
fun FolderPickerDialog(
  title: String,
  nodes: List<FolderNode>,
  currentFolderId: String?,
  onPick: (String?) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      LazyColumn {
        item {
          PickerRow(
            label = stringResource(R.string.no_folder),
            depth = 0,
            selected = currentFolderId == null,
            onClick = { onPick(null) },
          )
        }
        items(nodes, key = { it.folder.id }) { node ->
          PickerRow(
            label = node.folder.name,
            depth = node.depth,
            selected = node.folder.id == currentFolderId,
            onClick = { onPick(node.folder.id) },
          )
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

@Composable
private fun PickerRow(
  label: String,
  depth: Int,
  selected: Boolean,
  onClick: () -> Unit,
) {
  // un sous-dossier est lu avec son niveau : deux dossiers de même nom restent distincts
  val description = if (depth == 0) label else stringResource(R.string.subfolder_level, label, depth + 1)
  Column {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyLarge,
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .clickable(onClick = onClick)
          .semantics {
            role = Role.Button
            this.selected = selected
            contentDescription = description
          }.padding(start = (16 + depth * 20).dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    )
    HorizontalDivider()
  }
}
