package fr.tzimmer.indexnotes.ui.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.data.crypto.AutoLock
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.crypto.VaultStatus
import fr.tzimmer.indexnotes.data.local.NoteVersionEntity
import fr.tzimmer.indexnotes.data.repository.NoteContent
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.domain.EditHistory
import fr.tzimmer.indexnotes.domain.FolderNode
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.TagCount
import fr.tzimmer.indexnotes.domain.addChecklistItem
import fr.tzimmer.indexnotes.domain.folderTree
import fr.tzimmer.indexnotes.domain.folderWithDescendants
import fr.tzimmer.indexnotes.domain.tagCounts
import fr.tzimmer.indexnotes.domain.toggleChecklistItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * L'éditeur d'une note : titre et texte enregistrés automatiquement, [SAVE_DELAY_MS] après la
 * dernière frappe (anti-rebond), et une dernière fois en quittant l'éditeur.
 */
@HiltViewModel
class EditorViewModel
  @Inject
  constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: NotesRepository,
    private val vault: NoteVault,
    autoLock: AutoLock,
    syncPreferences: SyncPreferences,
  ) : ViewModel() {
    /** Locked notes go to Drive encrypted (otherwise they stay on this phone). */
    fun encryptionReady(): Boolean = vault.status.value == VaultStatus.READY

    val noteId: String = checkNotNull(savedStateHandle.get<String>("noteId"))

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _body = MutableStateFlow("")
    val body: StateFlow<String> = _body.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** La note est chargée (avant, les champs restent vides et ne s'enregistrent pas). */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _saved = MutableStateFlow(true)

    /** Tout est enregistré (false pendant l'attente de l'anti-rebond). */
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    private val _isNew = MutableStateFlow(false)

    /** La note vient d'être créée (vide) : le titre prend le focus. */
    val isNew: StateFlow<Boolean> = _isNew.asStateFlow()

    private val _folderId = MutableStateFlow<String?>(null)
    val folderId: StateFlow<String?> = _folderId.asStateFlow()

    /** The note is in a folder shared with this account in "lecture seule". */
    val readOnly: StateFlow<Boolean> =
      combine(syncPreferences.sharesFlow, repository.folders, _folderId) { shares, folders, folderId ->
        folderId != null && shares.any { it.readOnly && folderId in folderWithDescendants(it.folderId, folders) }
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** The note is in a shared folder that is not encrypted: locking it takes it out of the sharing. */
    val inReadableShare: StateFlow<Boolean> =
      combine(syncPreferences.sharesFlow, repository.folders, _folderId) { shares, folders, folderId ->
        folderId != null && shares.any { it.sealed.not() && folderId in folderWithDescendants(it.folderId, folders) }
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** Every note, for the links ("[[Titre]]") and the notes that mention this one. */
    val allNotes: StateFlow<List<Note>> =
      repository.notes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** A link to a note that does not exist yet: the note is created, in the same folder. */
    fun createLinked(
      title: String,
      onDone: (String) -> Unit,
    ) {
      viewModelScope.launch {
        val id = repository.createNote(_folderId.value)
        repository.updateNote(id, title.trim(), "")
        onDone(id)
      }
    }

    private val _pinned = MutableStateFlow(false)

    /** La note est épinglée en tête des listes. */
    val pinned: StateFlow<Boolean> = _pinned.asStateFlow()

    private val _locked = MutableStateFlow(false)

    /** La note est verrouillée (son texte demande l'empreinte ou le code du téléphone). */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private val _unlocked = MutableStateFlow(false)

    /** Déverrouillée pour cette ouverture de l'éditeur (après l'empreinte). */
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    init {
      // back after the delay: the note asks for the fingerprint again
      viewModelScope.launch { autoLock.epoch.drop(1).collect { _unlocked.value = false } }
    }

    private val _reminderAt = MutableStateFlow<Long?>(null)

    /** The reminder of the note; null: none. */
    val reminderAt: StateFlow<Long?> = _reminderAt.asStateFlow()

    /** Every tag of the notes, to insert one in a tap. */
    val tags: StateFlow<List<TagCount>> =
      repository.notes.map { tagCounts(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** The earlier versions of this note. */
    val versions: StateFlow<List<NoteVersionEntity>> =
      repository.observeVersions(noteId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** Puts an earlier version back, as one step that "Annuler" can undo. */
    fun restore(version: NoteVersionEntity) = change(NoteContent(version.title, version.body), step = true)

    /** Sets the reminder ([at] null: removed); the text being typed is not touched. */
    fun setReminder(at: Long?) {
      _reminderAt.value = at
      viewModelScope.launch { repository.setReminder(noteId, at) }
    }

    val tree: StateFlow<List<FolderNode>> =
      combine(repository.folders, repository.notes) { folders, notes -> folderTree(folders, notes) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private var saveJob: Job? = null
    private var deleted = false

    // le contenu enregistré sur lequel l'éditeur s'appuie, pour reconnaître un conflit
    private var base: NoteContent? = null
    private var titleAtOpening = ""

    private val _updatedElsewhere = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** La note vient d'être mise à jour depuis un autre appareil (à annoncer). */
    val updatedElsewhere: SharedFlow<Unit> = _updatedElsewhere.asSharedFlow()

    init {
      viewModelScope.launch {
        val note = repository.observeNote(noteId).first()
        if (note != null) {
          _title.value = note.title
          _body.value = note.body
          _folderId.value = note.folderId
          _locked.value = note.locked
          _pinned.value = note.pinned
          _reminderAt.value = note.reminderAt
          _isNew.value = note.title.isBlank() && note.body.isBlank()
          base = NoteContent(note.title, note.body)
          titleAtOpening = note.title
        }
        _loaded.value = true

        // modifiée ailleurs (synchronisation) pendant que l'éditeur est ouvert : si rien n'est en
        // cours de frappe, l'éditeur affiche la nouvelle version ; sinon l'enregistrement suivant
        // gardera l'autre version en copie « (conflit) »
        var before = note
        repository.observeNote(noteId).collect { current ->
          // a reminder that rang, or was changed on another device
          if (current != null) _reminderAt.value = current.reminderAt
          // locked, pinned or moved on another device while it is open here
          if (current != null && current.locked != before?.locked) _locked.value = current.locked
          if (current != null && current.pinned != before?.pinned) _pinned.value = current.pinned
          if (current != null && current.folderId != before?.folderId) _folderId.value = current.folderId
          before = current ?: before
          val content = current?.let { NoteContent(it.title, it.body) } ?: return@collect
          if (content == base || _saved.value.not()) return@collect
          base = content
          if (content != NoteContent(_title.value, _body.value)) {
            _title.value = content.title
            _body.value = content.body
            _updatedElsewhere.tryEmit(Unit)
          }
        }
      }
    }

    private val history = EditHistory<NoteContent>()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    fun setTitle(value: String) = change(NoteContent(value, _body.value))

    fun setBody(value: String) = change(NoteContent(_title.value, value))

    /**
     * Une modification : l'état quitté rejoint l'historique (une frappe continue n'y compte que
     * pour une étape), puis la note est enregistrée après l'anti-rebond. [step] : une action
     * de la barre d'outils, toujours annulable à elle seule.
     */
    private fun change(
      content: NoteContent,
      step: Boolean = false,
    ) {
      val current = NoteContent(_title.value, _body.value)
      if (content == current) return
      if (_loaded.value) history.record(current, System.currentTimeMillis(), step)
      apply(content)
    }

    private fun apply(content: NoteContent) {
      _title.value = content.title
      _body.value = content.body
      _canUndo.value = history.canUndo
      _canRedo.value = history.canRedo
      scheduleSave()
    }

    /** « Annuler » : revient à l'état d'avant la dernière modification. */
    fun undo(): Boolean = history.undo(NoteContent(_title.value, _body.value))?.let { apply(it) } != null

    /** « Rétablir » : refait la modification annulée. */
    fun redo(): Boolean = history.redo(NoteContent(_title.value, _body.value))?.let { apply(it) } != null

    /** Remplace le texte depuis la barre d'outils (puce…), comme une étape à part. */
    fun setBodyAsStep(value: String) = change(NoteContent(_title.value, value), step = true)

    private fun scheduleSave() {
      if (_loaded.value.not()) return
      _saved.value = false
      saveJob?.cancel()
      saveJob =
        viewModelScope.launch {
          delay(SAVE_DELAY_MS)
          val content = NoteContent(_title.value, _body.value)
          repository.updateNote(noteId, content.title, content.body, base)
          base = content
          _saved.value = true
        }
    }

    /** Coche ou décoche la case de la ligne [line] du texte. */
    fun toggleChecklist(line: Int) = setBodyAsStep(toggleChecklistItem(_body.value, line))

    /** Ajoute une case non cochée à la fin du texte. */
    fun addChecklist(text: String) = setBodyAsStep(addChecklistItem(_body.value, text))

    /** Ajoute le texte dicté à la fin, sur une nouvelle ligne. */
    fun appendDictation(text: String) {
      val spoken = text.trim()
      if (spoken.isEmpty()) return
      setBodyAsStep(if (_body.value.isBlank()) spoken else _body.value.trimEnd() + "\n" + spoken)
    }

    /** La note telle qu'elle est à l'écran, pour la partager ou l'exporter. */
    fun current(): Note = Note(noteId, _folderId.value, _title.value, _body.value, createdAt = 0, updatedAt = 0)

    /** Épingle la note en tête des listes, ou l'en retire. */
    fun setPinned(pinned: Boolean) {
      _pinned.value = pinned
      viewModelScope.launch { repository.setPinned(noteId, pinned) }
    }

    /** L'empreinte a été reconnue : le texte s'affiche pour cette ouverture. */
    fun unlock() {
      _unlocked.value = true
    }

    /** The recovery code instead of the fingerprint, on a phone without a screen lock. */
    fun unlockWithCode(
      code: String,
      onDone: (Boolean) -> Unit,
    ) {
      viewModelScope.launch {
        val ok = withContext(Dispatchers.Default) { vault.isRecoveryCode(code) }
        if (ok) unlock()
        onDone(ok)
      }
    }

    /** Verrouille la note (elle reste ouverte jusqu'à la sortie de l'éditeur) ou retire le verrou. */
    fun setLocked(locked: Boolean) {
      _locked.value = locked
      _unlocked.value = true
      viewModelScope.launch { repository.setLocked(noteId, locked) }
    }

    fun move(folderId: String?) {
      _folderId.value = folderId
      viewModelScope.launch { repository.moveNote(noteId, folderId) }
    }

    fun delete() {
      deleted = true
      saveJob?.cancel()
      repository.deleteOnLeave(noteId)
    }

    override fun onCleared() {
      // l'éditeur se ferme : dernier enregistrement (et une note restée vide n'est pas gardée)
      if (deleted.not() && _loaded.value) repository.saveOnLeave(noteId, _title.value, _body.value, base, titleAtOpening)
    }

    private companion object {
      const val SAVE_DELAY_MS = 600L
      const val STOP_MS = 5_000L
    }
  }
