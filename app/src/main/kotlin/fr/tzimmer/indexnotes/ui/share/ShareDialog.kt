package fr.tzimmer.indexnotes.ui.share

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.isReadableShare
import fr.tzimmer.indexnotes.domain.matches
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.navigation.LaunchAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ShareViewModel
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val repository: NotesRepository,
  ) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** The notes the text can be added to: the ones found, or the latest notes. */
    val targets: StateFlow<List<Note>> =
      combine(_query, repository.notes) { query, notes -> query to notes }
        .mapLatest { (query, notes) ->
          val pool =
            if (query.isBlank()) {
              notes
            } else {
              val found = repository.search(query)?.ids?.toSet()
              if (found != null) notes.filter { it.id in found } else notes.filter { matches(it, query) }
            }
          pool.sortedByDescending { it.updatedAt }.take(MAX_TARGETS)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    fun setQuery(value: String) {
      _query.value = value
    }

    /** The text received: the shared text, or the content of the shared text file. */
    suspend fun textOf(share: LaunchAction.Share): String =
      withContext(Dispatchers.IO) {
        share.text ?: share.stream?.takeIf { isReadableShare(it.scheme, it.authority, context.packageName) }?.let { uri ->
          runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
              val out = ByteArrayOutputStream()
              val buffer = ByteArray(BUFFER)
              while (out.size() < MAX_BYTES) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
              }
              out.toByteArray().decodeToString()
            }
          }.getOrNull()
        } ?: ""
      }

    fun createNote(
      subject: String?,
      text: String,
      onDone: (String) -> Unit,
    ) {
      viewModelScope.launch { onDone(repository.createNoteWithText(subject.orEmpty(), text)) }
    }

    fun append(
      noteId: String,
      text: String,
      onDone: () -> Unit,
    ) {
      viewModelScope.launch {
        repository.appendToNote(noteId, text)
        onDone()
      }
    }

    private companion object {
      const val STOP_MS = 5_000L
      const val MAX_TARGETS = 20
      const val BUFFER = 8192
      const val MAX_BYTES = 1024 * 1024
    }
  }

/**
 * Text received from another app ("Partager", or "IndexNotes" in the menu of a selected text):
 * a new note, or added at the end of an existing note found by the search.
 */
@Composable
fun ShareDialog(
  share: LaunchAction.Share,
  onOpenNote: (String) -> Unit,
  onDismiss: () -> Unit,
  viewModel: ShareViewModel = hiltViewModel(),
) {
  var text by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(share) { text = viewModel.textOf(share) }
  val query by viewModel.query.collectAsStateWithLifecycle()
  val targets by viewModel.targets.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val untitled = stringResource(R.string.untitled_note)
  val received = text

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.share_in_title)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        when {
          received == null -> {
            Text(stringResource(R.string.share_in_loading))
          }

          received.isBlank() -> {
            Text(stringResource(R.string.share_in_empty))
          }

          else -> {
            Text(
              received.take(PREVIEW) + if (received.length > PREVIEW) "…" else "",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
              onClick = {
                viewModel.createNote(share.subject, received) { id ->
                  announce(resources.getString(R.string.share_in_created))
                  onOpenNote(id)
                }
              },
              modifier = Modifier.padding(top = 12.dp),
            ) { Text(stringResource(R.string.share_in_new)) }
            Text(
              stringResource(R.string.share_in_append),
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
            )
            OutlinedTextField(
              value = query,
              onValueChange = viewModel::setQuery,
              singleLine = true,
              label = { Text(stringResource(R.string.share_in_search)) },
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              pluralStringResource(R.plurals.share_in_targets, targets.size, targets.size),
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            targets.forEach { note ->
              val name = displayTitle(note, untitled)
              TextButton(
                onClick = {
                  viewModel.append(note.id, received) {
                    announce(resources.getString(R.string.share_in_appended, name))
                    onOpenNote(note.id)
                  }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
              ) { Text(stringResource(R.string.share_in_append_to, name), modifier = Modifier.fillMaxWidth()) }
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

private const val PREVIEW = 300
