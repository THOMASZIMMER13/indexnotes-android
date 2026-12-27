package fr.tzimmer.indexnotes.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.data.backup.BackupManager
import fr.tzimmer.indexnotes.data.backup.BackupPasswordException
import fr.tzimmer.indexnotes.data.backup.ImportPlan
import fr.tzimmer.indexnotes.data.backup.ImportSummary
import fr.tzimmer.indexnotes.data.backup.NoteImporter
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.DrivePermission
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import fr.tzimmer.indexnotes.data.sync.Share
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.data.sync.SyncProvider
import fr.tzimmer.indexnotes.domain.FolderNode
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.SearchFilters
import fr.tzimmer.indexnotes.domain.SortOrder
import fr.tzimmer.indexnotes.domain.TagCount
import fr.tzimmer.indexnotes.domain.filterNotes
import fr.tzimmer.indexnotes.domain.folderTree
import fr.tzimmer.indexnotes.domain.matches
import fr.tzimmer.indexnotes.domain.openTasks
import fr.tzimmer.indexnotes.domain.sortNotes
import fr.tzimmer.indexnotes.domain.startOfToday
import fr.tzimmer.indexnotes.domain.tagCounts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** L'écran principal : l'arborescence des dossiers, le compte des notes, la recherche. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel
  @Inject
  constructor(
    private val repository: NotesRepository,
    private val backup: BackupManager,
    private val importer: NoteImporter,
    private val sync: DriveSyncManager,
    syncPreferences: SyncPreferences,
  ) : ViewModel() {
    /** Écrit la sauvegarde ZIP dans [uri] ; [onDone] reçoit le nombre de notes, ou null en cas d'échec. */
    fun exportBackup(
      uri: Uri,
      untitled: String,
      password: String?,
      onDone: (Int?) -> Unit,
    ) {
      viewModelScope.launch {
        onDone(runCatchingNonCancel { backup.export(uri, untitled, password) })
      }
    }

    /** Restaure la sauvegarde ZIP [uri] ; [onDone] reçoit le bilan, ou null si le fichier est illisible. */
    fun importBackup(
      uri: Uri,
      password: String?,
      onDone: (RestoreResult) -> Unit,
    ) {
      viewModelScope.launch {
        val result =
          try {
            RestoreResult.Done(backup.import(uri, password))
          } catch (error: CancellationException) {
            throw error
          } catch (error: BackupPasswordException) {
            if (error.wrong) RestoreResult.WrongPassword else RestoreResult.NeedsPassword
          } catch (error: Exception) {
            RestoreResult.Failed
          }
        onDone(result)
      }
    }

    /** Notes from other apps ([uris]: files or ZIP archives), into a new folder [folderName]. */
    fun importNotes(
      uris: List<Uri>,
      folderName: String,
      onDone: (ImportSummary?) -> Unit,
    ) {
      viewModelScope.launch { onDone(runCatchingNonCancel { importer.import(uris, folderName) }) }
    }

    private suspend fun <T> runCatchingNonCancel(block: suspend () -> T): T? =
      try {
        block()
      } catch (error: CancellationException) {
        throw error
      } catch (error: Exception) {
        null
      }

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
    private val _filters = MutableStateFlow(SearchFilters())

    /** The search filters; the tag is also chosen with the tags of the home screen. */
    val filters: StateFlow<SearchFilters> = _filters.asStateFlow()

    /** Every tag of the notes, with its number of notes. */
    val tags: StateFlow<List<TagCount>> =
      repository.notes.map { tagCounts(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private val found =
      combine(_query, repository.notes) { query, _ -> query }
        .mapLatest { query -> if (query.isBlank()) null else repository.search(query) }

    /** The passage found in each note, read by TalkBack after the title. */
    val snippets: StateFlow<Map<String, String>> =
      found.map { it?.snippets.orEmpty() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyMap())

    /** The open boxes of every note, for "Tâches et actions". */
    val openTaskCount: StateFlow<Int> =
      repository.notes
        .map { notes -> openTasks(notes).sumOf { it.tasks.size } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), 0)

    val searchResults: StateFlow<List<Note>?> =
      combine(_query, repository.notes, _filters, found) { query, notes, filters, results ->
        if (query.isBlank() && filters.narrows.not()) {
          null
        } else {
          val ids = results?.ids
          val list = filterNotes(notes, query, filters, startOfToday(System.currentTimeMillis()), ids?.toSet())
          if (ids == null) {
            sortNotes(list, SortOrder.MODIFIED)
          } else {
            // the best matches first, as the index ranks them
            val rank = ids.withIndex().associate { it.value to it.index }
            list.sortedWith(compareByDescending<Note> { it.pinned }.thenBy { rank[it.id] ?: Int.MAX_VALUE })
          }
        }
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

    fun setFilters(value: SearchFilters) {
      _filters.value = value
    }

    /** Selects the tag [tag] as a filter, or removes it if it was selected. */
    fun toggleTag(tag: String) {
      _filters.value = _filters.value.let { it.copy(tag = if (it.tag == tag) null else tag) }
    }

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

    /** The shared folders, shown in their own section. */
    val shares: StateFlow<List<Share>> = syncPreferences.sharesFlow

    /** Sharing between people exists on Google Drive only. */
    val canShare: StateFlow<Boolean> =
      sync.provider
        .map { sync.googleAvailable && it == SyncProvider.GOOGLE_DRIVE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sync.googleAvailable && sync.provider.value == SyncProvider.GOOGLE_DRIVE)

    fun shareFolder(
      folderId: String,
      email: String,
      readOnly: Boolean,
      onDone: (String?, String?) -> Unit,
    ) = sync.shareFolder(folderId, email, readOnly, onDone)

    fun encryptShare(
      share: Share,
      onDone: (Unit?, String?) -> Unit,
    ) = sync.encryptShare(share, onDone)

    fun listAccess(
      share: Share,
      onDone: (List<DrivePermission>?, String?) -> Unit,
    ) = sync.listAccess(share, onDone)

    fun removeAccess(
      share: Share,
      permissionId: String,
      onDone: (Unit?, String?) -> Unit,
    ) = sync.removeAccess(share, permissionId, onDone)

    fun endShare(
      share: Share,
      onDone: (String?, String?) -> Unit,
    ) = sync.endShare(share, onDone)

    private companion object {
      const val STOP_MS = 5_000L
    }
  }

/** What a restore gave: the summary, or why it did not happen. */
sealed interface RestoreResult {
  data class Done(
    val plan: ImportPlan,
  ) : RestoreResult

  data object NeedsPassword : RestoreResult

  data object WrongPassword : RestoreResult

  data object Failed : RestoreResult
}
