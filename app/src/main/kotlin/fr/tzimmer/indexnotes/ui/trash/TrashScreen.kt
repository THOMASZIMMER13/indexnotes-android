package fr.tzimmer.indexnotes.ui.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.Folder
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.trashDaysLeft
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.LocalNow
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.relativeDate
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TrashViewModel
  @Inject
  constructor(
    private val repository: NotesRepository,
  ) : ViewModel() {
    val folders: StateFlow<List<Folder>> =
      repository.trashedFolders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())
    val notes: StateFlow<List<Note>> =
      repository.trashedNotes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    fun restoreNote(id: String) = viewModelScope.launch { repository.restoreNote(id) }

    fun restoreFolder(id: String) = viewModelScope.launch { repository.restoreFolder(id) }

    fun purgeNote(id: String) = viewModelScope.launch { repository.purgeNote(id) }

    fun purgeFolder(id: String) = viewModelScope.launch { repository.purgeFolder(id) }

    fun emptyTrash() = viewModelScope.launch { repository.emptyTrash() }

    private companion object {
      const val STOP_MS = 5_000L
    }
  }

/** Ce qui sera effacé, en attente de confirmation. */
private sealed interface Purge {
  data class OneNote(
    val note: Note,
  ) : Purge

  data class OneFolder(
    val folder: Folder,
  ) : Purge

  data object All : Purge
}

/**
 * « Supprimées récemment » : dossiers puis notes, chacun lu avec sa date de suppression et les
 * jours qu'il lui reste ; « Restaurer » et « Supprimer définitivement » dans le menu d'actions
 * TalkBack et en boutons ; « Tout supprimer » en haut. Effacé de lui-même après 30 jours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
  onBack: () -> Unit,
  viewModel: TrashViewModel = hiltViewModel(),
) {
  val folders by viewModel.folders.collectAsStateWithLifecycle()
  val notes by viewModel.notes.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  var purge by remember { mutableStateOf<Purge?>(null) }
  val title = stringResource(R.string.trash_title)
  val untitled = stringResource(R.string.untitled_note)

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
        actions = {
          if (folders.isNotEmpty() || notes.isNotEmpty()) {
            TextButton(onClick = { purge = Purge.All }) { Text(stringResource(R.string.trash_empty_all)) }
          }
        },
      )
    },
  ) { padding ->
    LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
      item(key = "info") {
        Text(
          stringResource(R.string.trash_info),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      }

      if (folders.isEmpty() && notes.isEmpty()) {
        item(key = "empty") { Text(stringResource(R.string.trash_nothing), modifier = Modifier.padding(16.dp)) }
      }

      if (folders.isNotEmpty()) item(key = "h_folders") { SectionHeader(stringResource(R.string.section_folders)) }
      items(folders, key = { "f-" + it.id }) { folder ->
        TrashRow(
          label = folder.name,
          deletedAt = folder.deletedAt ?: 0L,
          onRestore = {
            viewModel.restoreFolder(folder.id)
            announce(resources.getString(R.string.trash_restored, folder.name))
          },
          onPurge = { purge = Purge.OneFolder(folder) },
        )
      }

      if (notes.isNotEmpty()) item(key = "h_notes") { SectionHeader(stringResource(R.string.trash_notes)) }
      items(notes, key = { "n-" + it.id }) { note ->
        val noteTitle = displayTitle(note, untitled)
        TrashRow(
          label = noteTitle,
          deletedAt = note.deletedAt ?: 0L,
          onRestore = {
            viewModel.restoreNote(note.id)
            announce(resources.getString(R.string.trash_restored, noteTitle))
          },
          onPurge = { purge = Purge.OneNote(note) },
        )
      }
    }
  }

  purge?.let { current ->
    ConfirmDialog(
      title = stringResource(if (current == Purge.All) R.string.trash_empty_all_title else R.string.trash_purge_title),
      text = stringResource(R.string.trash_purge_text),
      confirmLabel = stringResource(R.string.trash_purge),
      onConfirm = {
        when (current) {
          is Purge.OneNote -> viewModel.purgeNote(current.note.id)
          is Purge.OneFolder -> viewModel.purgeFolder(current.folder.id)
          Purge.All -> viewModel.emptyTrash()
        }
        announce(resources.getString(R.string.trash_purged))
        purge = null
      },
      onDismiss = { purge = null },
    )
  }
}

/** Un élément supprimé : lu « Nom, supprimé il y a 3 jours, effacé dans 27 jours ». */
@Composable
private fun TrashRow(
  label: String,
  deletedAt: Long,
  onRestore: () -> Unit,
  onPurge: () -> Unit,
) {
  val now = LocalNow.current
  val daysLeft = trashDaysLeft(deletedAt, now)
  val description = stringResource(R.string.trash_item_a11y, label, relativeDate(deletedAt, now), daysLeft)
  val restoreLabel = stringResource(R.string.trash_restore)
  val purgeLabel = stringResource(R.string.trash_purge)

  Column {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 56.dp)
          .semantics(mergeDescendants = true) {
            contentDescription = description
            customActions =
              listOf(
                CustomAccessibilityAction(restoreLabel) {
                  onRestore()
                  true
                },
                CustomAccessibilityAction(purgeLabel) {
                  onPurge()
                  true
                },
              )
          }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      Text(label, style = MaterialTheme.typography.titleMedium)
      Text(description.removePrefix("$label, "), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)) {
      OutlinedButton(onClick = onRestore, modifier = Modifier.semantics { contentDescription = "$restoreLabel, $label" }) {
        Text(restoreLabel)
      }
      OutlinedButton(onClick = onPurge, modifier = Modifier.semantics { contentDescription = "$purgeLabel, $label" }) {
        Text(purgeLabel)
      }
    }
    HorizontalDivider()
  }
}
