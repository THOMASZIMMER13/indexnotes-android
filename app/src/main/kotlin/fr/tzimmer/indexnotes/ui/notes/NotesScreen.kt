package fr.tzimmer.indexnotes.ui.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.SearchFilters
import fr.tzimmer.indexnotes.domain.SortOrder
import fr.tzimmer.indexnotes.ui.common.BottomSearchBar
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.FolderPickerDialog
import fr.tzimmer.indexnotes.ui.common.NoteRow
import fr.tzimmer.indexnotes.ui.common.ReminderDialog
import fr.tzimmer.indexnotes.ui.common.SearchFiltersDialog
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.common.reminderAnnouncement

/**
 * Les notes d'un dossier ou « Toutes les notes » : le tri en tête (annoncé quand il change),
 * la liste, puis la recherche et « Nouvelle note » (créée dans ce dossier) en bas.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(
  onBack: () -> Unit,
  onOpenNote: (String) -> Unit,
  viewModel: NotesViewModel = hiltViewModel(),
) {
  val notes by viewModel.notes.collectAsStateWithLifecycle()
  val snippets by viewModel.snippets.collectAsStateWithLifecycle()
  val query by viewModel.query.collectAsStateWithLifecycle()
  val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
  val folderName by viewModel.folderName.collectAsStateWithLifecycle()
  val tree by viewModel.tree.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  var moving by remember { mutableStateOf<Note?>(null) }
  var deleting by remember { mutableStateOf<Note?>(null) }
  var reminding by remember { mutableStateOf<Note?>(null) }
  var filtering by remember { mutableStateOf(false) }
  val filters by viewModel.filters.collectAsStateWithLifecycle()
  val tags by viewModel.tags.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val title = folderName ?: stringResource(R.string.all_notes)

  Scaffold(
    modifier = Modifier.semantics { paneTitle = title },
    topBar = {
      TopAppBar(
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
          }
        },
      )
    },
    bottomBar = {
      BottomSearchBar(
        query = query,
        onQueryChange = viewModel::setQuery,
        onNewNote = { viewModel.createNote(onOpenNote) },
        filtersActive = filters != SearchFilters(),
        onFilters = { filtering = true },
      )
    },
  ) { padding ->
    LazyColumn(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(padding)
          .semantics { traversalIndex = 0f },
    ) {
      item(key = "sort") {
        SortSelector(
          current = sortOrder,
          onSelect = { order ->
            viewModel.setSortOrder(order)
            announce(resources.getString(R.string.sort_changed, resources.getString(order.labelRes())))
          },
        )
      }

      // pendant une recherche : le nombre de notes trouvées, annoncé quand il change
      if (query.isNotBlank() || filters.narrows) {
        item(key = "search_count") {
          Text(
            text =
              if (notes.isEmpty()) {
                stringResource(R.string.search_none)
              } else {
                pluralStringResource(R.plurals.search_results, notes.size, notes.size)
              },
            style = MaterialTheme.typography.titleSmall,
            modifier =
              Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
          )
        }
      }

      if (notes.isEmpty() && query.isBlank()) {
        item(key = "empty") {
          Text(
            stringResource(R.string.notes_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }
      }

      items(notes, key = { it.id }) { note ->
        val pinLabel = stringResource(if (note.pinned) R.string.action_unpin else R.string.action_pin)
        val moveLabel = stringResource(R.string.action_move)
        val reminderLabel = stringResource(if (note.reminderAt == null) R.string.reminder_set else R.string.reminder_change)
        val deleteLabel = stringResource(R.string.action_delete)
        NoteRow(
          note = note,
          onOpen = { onOpenNote(note.id) },
          match = snippets[note.id],
          actions =
            listOf(
              CustomAccessibilityAction(pinLabel) {
                viewModel.setPinned(note.id, note.pinned.not())
                announce(resources.getString(if (note.pinned) R.string.note_unpinned else R.string.note_pinned))
                true
              },
              CustomAccessibilityAction(reminderLabel) {
                reminding = note
                true
              },
              CustomAccessibilityAction(moveLabel) {
                moving = note
                true
              },
              CustomAccessibilityAction(deleteLabel) {
                deleting = note
                true
              },
            ),
        )
      }
    }
  }

  moving?.let { note ->
    FolderPickerDialog(
      title = stringResource(R.string.move_note_title),
      nodes = tree,
      currentFolderId = note.folderId,
      onPick = { folderId ->
        viewModel.moveNote(note.id, folderId)
        val name = tree.firstOrNull { it.folder.id == folderId }?.folder?.name ?: resources.getString(R.string.no_folder)
        announce(resources.getString(R.string.note_moved, name))
        moving = null
      },
      onDismiss = { moving = null },
    )
  }

  reminding?.let { note ->
    ReminderDialog(
      current = note.reminderAt,
      onSet = { at, allowed ->
        viewModel.setReminder(note.id, at)
        announce(reminderAnnouncement(context, at, allowed))
        reminding = null
      },
      onDismiss = { reminding = null },
    )
  }

  if (filtering) {
    SearchFiltersDialog(
      filters = filters,
      inFolder = viewModel.folderId != null,
      tags = tags,
      resultCount = notes.size,
      onChange = viewModel::setFilters,
      onDismiss = { filtering = false },
    )
  }

  deleting?.let { note ->
    ConfirmDialog(
      title = stringResource(R.string.delete_note_title),
      text = stringResource(R.string.delete_note_text),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteNote(note.id)
        announce(resources.getString(R.string.note_deleted))
        deleting = null
      },
      onDismiss = { deleting = null },
    )
  }
}

fun SortOrder.labelRes(): Int =
  when (this) {
    SortOrder.MODIFIED -> R.string.sort_modified
    SortOrder.CREATED -> R.string.sort_created
    SortOrder.TITLE -> R.string.sort_title
  }

/** « Trier : date de modification » ; ouvre les choix, le tri actif y est « sélectionné ». */
@Composable
private fun SortSelector(
  current: SortOrder,
  onSelect: (SortOrder) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }

  Box(modifier = Modifier.padding(horizontal = 8.dp)) {
    TextButton(onClick = { expanded = true }) {
      Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null)
      Text(stringResource(R.string.sort_label, stringResource(current.labelRes())), modifier = Modifier.padding(start = 8.dp))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      SortOrder.entries.forEach { order ->
        DropdownMenuItem(
          text = { Text(stringResource(order.labelRes())) },
          leadingIcon =
            if (order == current) {
              { Icon(Icons.Filled.Check, contentDescription = null) }
            } else {
              null
            },
          onClick = {
            expanded = false
            onSelect(order)
          },
          modifier = Modifier.semantics { selected = order == current },
        )
      }
    }
  }
}
