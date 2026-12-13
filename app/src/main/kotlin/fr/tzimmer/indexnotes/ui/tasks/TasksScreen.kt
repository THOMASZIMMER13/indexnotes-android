package fr.tzimmer.indexnotes.ui.tasks

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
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
import fr.tzimmer.indexnotes.domain.ChecklistItem
import fr.tzimmer.indexnotes.domain.TaskGroup
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.openTasks
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TasksViewModel
  @Inject
  constructor(
    private val repository: NotesRepository,
  ) : ViewModel() {
    val groups: StateFlow<List<TaskGroup>> =
      repository.notes.map { openTasks(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** Ticks the box in its note; [onDone] receives false when the note changed meanwhile. */
    fun check(
      noteId: String,
      task: ChecklistItem,
      onDone: (Boolean) -> Unit,
    ) {
      viewModelScope.launch { onDone(repository.checkTask(noteId, task.line, task.text)) }
    }

    private companion object {
      const val STOP_MS = 5_000L
    }
  }

/**
 * "Tâches et actions": every box not ticked yet, under the title of its note (a heading, for
 * TalkBack's heading navigation). Ticking a box ticks it in the note; "Ouvrir la note" is in
 * its actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
  onBack: () -> Unit,
  onOpenNote: (String) -> Unit,
  viewModel: TasksViewModel = hiltViewModel(),
) {
  val groups by viewModel.groups.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val title = stringResource(R.string.tasks_title)
  val untitled = stringResource(R.string.untitled_note)
  val openLabel = stringResource(R.string.tasks_open_note)
  val emptyItem = stringResource(R.string.checklist_empty_item)
  val total = groups.sumOf { it.tasks.size }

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
  ) { padding ->
    LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
      item(key = "summary") {
        Text(
          if (total == 0) {
            stringResource(R.string.tasks_none)
          } else {
            pluralStringResource(R.plurals.tasks_summary, total, total, groups.size)
          },
          modifier = Modifier.padding(16.dp),
        )
      }
      groups.forEach { group ->
        item(key = "note_" + group.note.id) {
          Text(
            displayTitle(group.note, untitled),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
          )
        }
        items(group.tasks, key = { group.note.id + ":" + it.line }) { task ->
          val label = task.text.ifBlank { emptyItem }
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = false, role = Role.Checkbox) {
                  viewModel.check(group.note.id, task) { done ->
                    announce(
                      if (done) resources.getString(R.string.task_checked, label) else resources.getString(R.string.task_changed),
                    )
                  }
                }.semantics {
                  contentDescription = label
                  customActions =
                    listOf(
                      CustomAccessibilityAction(openLabel) {
                        onOpenNote(group.note.id)
                        true
                      },
                    )
                }.padding(horizontal = 16.dp),
          ) {
            Checkbox(checked = false, onCheckedChange = null)
            Text(label, modifier = Modifier.padding(start = 12.dp))
          }
        }
      }
    }
  }
}
