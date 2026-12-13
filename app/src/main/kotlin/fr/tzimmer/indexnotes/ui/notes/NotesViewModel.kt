package fr.tzimmer.indexnotes.ui.notes

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.FolderNode
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.SearchFilters
import fr.tzimmer.indexnotes.domain.SortOrder
import fr.tzimmer.indexnotes.domain.TagCount
import fr.tzimmer.indexnotes.domain.filterNotes
import fr.tzimmer.indexnotes.domain.folderTree
import fr.tzimmer.indexnotes.domain.folderWithDescendants
import fr.tzimmer.indexnotes.domain.matches
import fr.tzimmer.indexnotes.domain.sortNotes
import fr.tzimmer.indexnotes.domain.startOfToday
import fr.tzimmer.indexnotes.domain.tagCounts
import fr.tzimmer.indexnotes.ui.navigation.ALL_NOTES
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Les notes d'un dossier (ou toutes), triées et filtrées par la recherche. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NotesViewModel
  @Inject
  constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: NotesRepository,
  ) : ViewModel() {
    /** Le dossier affiché ; null pour « Toutes les notes ». */
    val folderId: String? = savedStateHandle.get<String>("folderId")?.takeIf { it != ALL_NOTES }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _sortOrder = MutableStateFlow(SortOrder.MODIFIED)
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    /** Le nom du dossier ; null pour « Toutes les notes » (ou un dossier supprimé). */
    val folderName: StateFlow<String?> =
      (folderId?.let { id -> repository.observeFolder(id).map { it?.name } } ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    private val _filters = MutableStateFlow(SearchFilters())

    /** The search filters (scope, pinned notes, period, tag). */
    val filters: StateFlow<SearchFilters> = _filters.asStateFlow()

    // the folder, with its subfolders when asked
    private val scoped =
      combine(repository.notes, repository.folders, _filters) { all, folders, filters ->
        when {
          folderId == null -> all
          filters.withSubfolders -> folderWithDescendants(folderId, folders).let { ids -> all.filter { it.folderId in ids } }
          else -> all.filter { it.folderId == folderId }
        }
      }

    /** The tags of the notes shown, to filter on one of them. */
    val tags: StateFlow<List<TagCount>> =
      scoped.map { tagCounts(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private val found =
      combine(_query, repository.notes) { query, _ -> query }
        .mapLatest { query -> if (query.isBlank()) null else repository.search(query) }

    /** The passage found in each note, read by TalkBack after the title. */
    val snippets: StateFlow<Map<String, String>> =
      found.map { it?.snippets.orEmpty() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    val notes: StateFlow<List<Note>> =
      combine(scoped, _query, _sortOrder, _filters, found) { inScope, query, order, filters, results ->
        sortNotes(filterNotes(inScope, query, filters, startOfToday(System.currentTimeMillis()), results?.ids?.toSet()), order)
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    fun setFilters(value: SearchFilters) {
      _filters.value = value
    }

    fun setReminder(
      id: String,
      at: Long?,
    ) {
      viewModelScope.launch { repository.setReminder(id, at) }
    }

    /** L'arborescence, pour choisir où déplacer une note. */
    val tree: StateFlow<List<FolderNode>> =
      combine(repository.folders, repository.notes) { folders, notes -> folderTree(folders, notes) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    fun setQuery(value: String) {
      _query.value = value
    }

    fun setSortOrder(order: SortOrder) {
      _sortOrder.value = order
    }

    /** Une nouvelle note dans ce dossier ; [onCreated] reçoit son identifiant pour l'ouvrir. */
    fun createNote(onCreated: (String) -> Unit) {
      viewModelScope.launch { onCreated(repository.createNote(folderId)) }
    }

    fun setPinned(
      id: String,
      pinned: Boolean,
    ) {
      viewModelScope.launch { repository.setPinned(id, pinned) }
    }

    fun moveNote(
      id: String,
      folderId: String?,
    ) {
      viewModelScope.launch { repository.moveNote(id, folderId) }
    }

    fun deleteNote(id: String) {
      viewModelScope.launch { repository.deleteNote(id) }
    }

    private companion object {
      const val STOP_MS = 5_000L
    }
  }
