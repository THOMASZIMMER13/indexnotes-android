package fr.tzimmer.indexnotes.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.FolderNode
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.SortOrder
import fr.tzimmer.indexnotes.domain.folderTree
import fr.tzimmer.indexnotes.domain.matches
import fr.tzimmer.indexnotes.domain.sortNotes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** L'écran principal : l'arborescence des dossiers, le compte des notes, la recherche. */
@HiltViewModel
class HomeViewModel
  @Inject
  constructor(
    private val repository: NotesRepository,
  ) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _editMode = MutableStateFlow(false)

    /** Le mode « Modifier » : les actions sur les dossiers deviennent visibles. */
    val editMode: StateFlow<Boolean> = _editMode.asStateFlow()

    val tree: StateFlow<List<FolderNode>> =
      combine(repository.folders, repository.notes) { folders, notes -> folderTree(folders, notes) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** Ce qu'il y a dans « Supprimées récemment » (dossiers et notes). */
    val trashCount: StateFlow<Int> =
      combine(repository.trashedFolders, repository.trashedNotes) { folders, notes -> folders.size + notes.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), 0)

    val totalNotes: StateFlow<Int> =
      repository.notes.map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), 0)

    /** Les notes trouvées (titre et texte), null sans recherche. */
    val searchResults: StateFlow<List<Note>?> =
      combine(_query, repository.notes) { query, notes ->
        if (query.isBlank()) null else sortNotes(notes.filter { matches(it, query) }, SortOrder.MODIFIED)
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    fun setQuery(value: String) {
      _query.value = value
    }

    fun toggleEditMode() {
      _editMode.value = _editMode.value.not()
    }

    fun createFolder(
      name: String,
      parentId: String?,
    ) {
      viewModelScope.launch { repository.createFolder(name, parentId) }
    }

    fun renameFolder(
      id: String,
      name: String,
    ) {
      viewModelScope.launch { repository.renameFolder(id, name) }
    }

    fun moveFolder(
      id: String,
      parentId: String?,
    ) {
      viewModelScope.launch { repository.moveFolder(id, parentId) }
    }

    fun deleteFolder(id: String) {
      viewModelScope.launch { repository.deleteFolder(id) }
    }

    fun setPinned(
      id: String,
      pinned: Boolean,
    ) {
      viewModelScope.launch { repository.setPinned(id, pinned) }
    }

    fun deleteNote(id: String) {
      viewModelScope.launch { repository.deleteNote(id) }
    }

    /** Une nouvelle note, sans dossier ; [onCreated] reçoit son identifiant pour l'ouvrir. */
    fun createNote(onCreated: (String) -> Unit) {
      viewModelScope.launch { onCreated(repository.createNote(folderId = null)) }
    }

    private companion object {
      const val STOP_MS = 5_000L
    }
  }
