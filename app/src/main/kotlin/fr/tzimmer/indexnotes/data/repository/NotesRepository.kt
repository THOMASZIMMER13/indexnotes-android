package fr.tzimmer.indexnotes.data.repository

import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.local.NoteVersionDao
import fr.tzimmer.indexnotes.data.local.NoteVersionEntity
import fr.tzimmer.indexnotes.data.local.SearchDao
import fr.tzimmer.indexnotes.data.local.exactSearch
import fr.tzimmer.indexnotes.data.local.trigramSearch
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.domain.Folder
import fr.tzimmer.indexnotes.domain.ImportedNote
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.PendingPurge
import fr.tzimmer.indexnotes.domain.canBeLinked
import fr.tzimmer.indexnotes.domain.checklistItems
import fr.tzimmer.indexnotes.domain.conflictTitle
import fr.tzimmer.indexnotes.domain.folderWithDescendants
import fr.tzimmer.indexnotes.domain.ftsExpression
import fr.tzimmer.indexnotes.domain.fuzzyMatches
import fr.tzimmer.indexnotes.domain.isTrashExpired
import fr.tzimmer.indexnotes.domain.normalize
import fr.tzimmer.indexnotes.domain.parseSearch
import fr.tzimmer.indexnotes.domain.renameLinks
import fr.tzimmer.indexnotes.domain.toggleChecklistItem
import fr.tzimmer.indexnotes.domain.trigramExpression
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Les dossiers et les notes : tout passe par la base locale (hors ligne d'abord). Chaque
 * modification marque l'élément « à synchroniser » (dirty), pour Google Drive.
 */
@Singleton
class NotesRepository
  @Inject
  constructor(
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    private val syncPreferences: SyncPreferences,
    private val versionDao: NoteVersionDao,
    private val searchDao: SearchDao,
    private val attachments: AttachmentStore,
  ) {
    // une horloge que les tests peuvent fixer
    internal var clock: () -> Long = System::currentTimeMillis

    /** A date after the change it replaces, even with a late clock; random, so as not to be another phone's. */
    private fun laterThan(
      previous: Long,
      now: Long = clock(),
    ) = maxOf(now, previous + Random.nextLong(1, MAX_STEP))

    val folders: Flow<List<Folder>> = folderDao.observeActive().map { list -> list.map { it.toFolder() } }

    val notes: Flow<List<Note>> = noteDao.observeActive().map { list -> list.map { it.toNote() } }

    fun observeFolder(id: String): Flow<Folder?> = folderDao.observe(id).map { it?.takeIf { f -> f.deletedAt == null }?.toFolder() }

    fun observeNote(id: String): Flow<Note?> = noteDao.observe(id).map { it?.takeIf { n -> n.deletedAt == null }?.toNote() }

    suspend fun createFolder(
      name: String,
      parentId: String?,
    ): String {
      val now = clock()
      val id = UUID.randomUUID().toString()
      folderDao.upsert(FolderEntity(id = id, parentId = parentId, name = name.trim(), createdAt = now, updatedAt = now))
      return id
    }

    suspend fun renameFolder(
      id: String,
      name: String,
    ) {
      val folder = folderDao.get(id) ?: return
      folderDao.upsert(folder.copy(name = name.trim(), updatedAt = laterThan(folder.updatedAt), dirty = true))
    }

    /** Place un dossier dans [parentId] (null : à la racine) ; jamais dans lui-même ni un de ses sous-dossiers. */
    suspend fun moveFolder(
      id: String,
      parentId: String?,
    ) {
      val folder = folderDao.get(id) ?: return
      if (parentId != null) {
        val all = folders.first()
        if (parentId in folderWithDescendants(id, all)) return
      }
      folderDao.upsert(folder.copy(parentId = parentId, updatedAt = laterThan(folder.updatedAt), dirty = true))
    }

    /** Met le dossier, ses sous-dossiers et leurs notes dans « Supprimés récemment ». */
    suspend fun deleteFolder(id: String) {
      val ids = folderWithDescendants(id, folders.first()).toList()
      val now = clock()
      noteDao.moveFolderNotesToTrash(ids, now)
      folderDao.moveToTrash(ids, now)
    }

    /** Une note vide dans [folderId] ; son identifiant, pour l'ouvrir dans l'éditeur. */
    suspend fun createNote(folderId: String?): String {
      val now = clock()
      val id = UUID.randomUUID().toString()
      noteDao.upsert(NoteEntity(id = id, folderId = folderId, title = "", body = "", createdAt = now, updatedAt = now))
      return id
    }

    /**
     * Enregistre le titre et le texte. [base] : le contenu sur lequel l'éditeur travaillait. Si
     * le texte enregistré a changé entre-temps (une synchronisation depuis un autre appareil),
     * cette autre version est gardée en copie « (conflit) » au lieu d'être écrasée. Épingler,
     * verrouiller ou déplacer la note ne compte pas : seul le contenu est comparé.
     */
    suspend fun updateNote(
      id: String,
      title: String,
      body: String,
      base: NoteContent? = null,
    ) {
      val note = noteDao.get(id)
      if (note == null) {
        // deleted for good on another device while it was being written here: the text comes first
        if (base != null && base != NoteContent(title, body) && (title.isNotBlank() || body.isNotBlank())) {
          val now = clock()
          noteDao.upsert(NoteEntity(id = id, folderId = null, title = title, body = body, createdAt = now, updatedAt = now))
        }
        return
      }
      if (note.title == title && note.body == body) return
      if (base != null && (note.title != base.title || note.body != base.body)) keepConflictCopy(note)
      noteDao.setContent(id, title, body, clock())
    }

    /** The note a recovered recording belongs to: if it was deleted for good meanwhile, a new one holds it. */
    suspend fun ensureNote(
      id: String,
      title: String,
    ) {
      if (noteDao.get(id) != null) return
      val now = clock()
      noteDao.upsert(NoteEntity(id = id, folderId = null, title = title, body = "", createdAt = now, updatedAt = now))
    }

    /** Garde [note] telle quelle dans une nouvelle note « (conflit) », dans le même dossier. */
    suspend fun keepConflictCopy(note: NoteEntity): String {
      val now = clock()
      val id = UUID.randomUUID().toString()
      noteDao.upsert(
        note.copy(
          id = id,
          title = conflictTitle(note.title, note.body),
          createdAt = now,
          updatedAt = now,
          pinned = false,
          deletedAt = null,
          dirty = true,
          syncedUpdatedAt = null,
        ),
      )
      return id
    }

    suspend fun moveNote(
      id: String,
      folderId: String?,
    ) = noteDao.setFolder(id, folderId, clock())

    suspend fun setPinned(
      id: String,
      pinned: Boolean,
    ) = noteDao.setPinned(id, pinned, clock())

    suspend fun deleteNote(id: String) = noteDao.moveToTrash(id, clock())

    /** Deletes the note even if the screen that asked closes at the same moment. */
    fun deleteOnLeave(id: String) {
      persistScope.launch { deleteNote(id) }
    }

    /** Every locked note is sent again to Drive, now encrypted. */
    suspend fun markLockedForUpload() = noteDao.markLockedDirty()

    /**
     * Notes from another app, in a new folder [folderName] with their own subfolders. A note
     * already here (same title and text) is left out. Returns the notes added and left out.
     */
    suspend fun importNotes(
      folderName: String,
      notes: List<ImportedNote>,
    ): Pair<Int, Int> {
      val key = { title: String, body: String -> title.trim() to body.trim() }
      val existing =
        noteDao
          .getAll()
          .filter { it.deletedAt == null }
          .map { key(it.title, it.body) }
          .toSet()
      val fresh = notes.filter { key(it.title, it.body) !in existing }.distinctBy { key(it.title, it.body) }
      if (fresh.isEmpty()) return 0 to notes.size

      val folders = mutableMapOf<List<String>, String>(emptyList<String>() to createFolder(folderName, null))

      suspend fun folderOf(path: List<String>): String {
        folders[path]?.let { return it }
        val id = createFolder(path.last(), folderOf(path.dropLast(1)))
        folders[path] = id
        return id
      }
      for (note in fresh) {
        val now = clock()
        val created = note.createdAt ?: note.updatedAt ?: now
        noteDao.upsert(
          NoteEntity(
            id = UUID.randomUUID().toString(),
            folderId = folderOf(note.folderPath),
            title = note.title.trim(),
            body = note.body,
            createdAt = created,
            updatedAt = note.updatedAt ?: created,
            pinned = note.pinned,
          ),
        )
      }
      return fresh.size to (notes.size - fresh.size)
    }

    /** The earlier versions of a note, the most recent first (kept on this phone only). */
    fun observeVersions(noteId: String): Flow<List<NoteVersionEntity>> = versionDao.observe(noteId)

    /** The reminder of a note ([at] null: removed), synced with the note. */
    suspend fun setReminder(
      id: String,
      at: Long?,
    ) = noteDao.setReminder(id, at, clock())

    /** The reminder [at] has rung: it leaves the note on every device. */
    suspend fun clearReminder(
      id: String,
      at: Long,
    ) = noteDao.clearReminder(id, at, clock())

    /** Verrouille ou déverrouille la note (l'empreinte ou le code du téléphone pour l'ouvrir). */
    suspend fun setLocked(
      id: String,
      locked: Boolean,
    ) = noteDao.setLocked(id, locked, clock())

    /**
     * Une note restée vide (ni titre ni texte) quand on quitte l'éditeur n'est pas gardée ; si elle
     * avait été synchronisée, son fichier part aussi de Drive (sinon elle reviendrait, pleine).
     */
    suspend fun discardIfEmpty(id: String) {
      val note = noteDao.get(id) ?: return
      if (note.title.isBlank() && note.body.isBlank() && attachments.isUsedBy(id).not()) purgeNote(id)
    }

    /** « Supprimés récemment » : les dossiers, puis les notes, les plus récents d'abord. */
    val trashedFolders: Flow<List<Folder>> = folderDao.observeTrashed().map { list -> list.map { it.toFolder() } }

    val trashedNotes: Flow<List<Note>> = noteDao.observeTrashed().map { list -> list.map { it.toNote() } }

    /**
     * The note [id] has a new title: the links of the other notes ("[[Ancien titre]]") follow it.
     * Not when another note still has the old title: the links may be meant for that one.
     */
    private suspend fun linksFollow(
      id: String,
      from: String,
    ) {
      val note = noteDao.get(id) ?: return
      if (note.deletedAt != null || canBeLinked(from).not() || canBeLinked(note.title).not()) return
      if (normalize(note.title) == normalize(from)) return
      val others = noteDao.getAll().filter { it.id != id && it.deletedAt == null }
      if (others.any { normalize(it.title) == normalize(from) }) return
      for (other in others) {
        val body = renameLinks(other.body, from, note.title)
        if (body != other.body) noteDao.setContent(other.id, other.title, body, clock())
      }
    }

    /** Remet la note en place : dans son dossier s'il existe encore, sinon sans dossier. */
    suspend fun restoreNote(id: String) {
      val note = noteDao.get(id) ?: return
      val folderAlive = note.folderId?.let { folderDao.get(it)?.deletedAt == null } ?: false
      noteDao.upsert(
        note.copy(deletedAt = null, folderId = note.folderId.takeIf { folderAlive }, updatedAt = laterThan(note.updatedAt), dirty = true),
      )
    }

    /**
     * Remet le dossier en place, avec les sous-dossiers et les notes supprimés en même temps que
     * lui ; à la racine si son dossier parent est encore supprimé.
     */
    suspend fun restoreFolder(id: String) {
      val folder = folderDao.get(id) ?: return
      val deletedAt = folder.deletedAt ?: return
      val now = clock()
      val all = folderDao.getAll()
      val parentAlive = folder.parentId?.let { parent -> all.firstOrNull { it.id == parent }?.deletedAt == null } ?: false
      val subtree = folderWithDescendants(id, all.map { it.toFolder() })

      all.filter { it.id in subtree && it.deletedAt == deletedAt }.forEach { entity ->
        val parentId = if (entity.id == id) entity.parentId.takeIf { parentAlive } else entity.parentId
        folderDao.upsert(entity.copy(deletedAt = null, parentId = parentId, updatedAt = laterThan(entity.updatedAt, now), dirty = true))
      }
      noteDao.getAll().filter { it.folderId in subtree && it.deletedAt == deletedAt }.forEach { note ->
        noteDao.upsert(note.copy(deletedAt = null, updatedAt = laterThan(note.updatedAt, now), dirty = true))
      }
    }

    /** Efface la note pour de bon (et son fichier sur Drive à la prochaine synchronisation). */
    suspend fun purgeNote(id: String) {
      val note = noteDao.get(id) ?: return
      // noted first: interrupted here, the note is simply still in the trash
      syncPreferences.addPendingRemoteDelete("note:$id", PendingPurge(note.syncedUpdatedAt, note.updatedAt))
      versionDao.deleteForNote(id)
      noteDao.delete(id)
      attachments.removeForNote(id)
    }

    /** Deleted for good on another device: erased here with its files, unless changed since [expected]. */
    suspend fun erasePurgedNote(
      id: String,
      expected: Long,
    ) {
      if (noteDao.deleteIfUnchanged(id, expected) == 0) return
      versionDao.deleteForNote(id)
      attachments.forgetForNote(id)
    }

    /** A text that a sync replaced stays in the versions of the note. */
    suspend fun keepVersion(note: NoteEntity) {
      if (note.title.isBlank() && note.body.isBlank()) return
      versionDao.keep(note.id, note.title, note.body, note.updatedAt, clock())
    }

    /** Efface le dossier pour de bon, avec ses sous-dossiers et ses notes supprimés. */
    suspend fun purgeFolder(id: String) {
      val all = folderDao.getAll()
      val subtree = folderWithDescendants(id, all.map { it.toFolder() })
      noteDao.getAll().filter { it.folderId in subtree && it.deletedAt != null }.forEach { purgeNote(it.id) }
      all.filter { it.id in subtree && it.deletedAt != null }.forEach { folder ->
        syncPreferences.addPendingRemoteDelete("folder:${folder.id}", PendingPurge(folder.syncedUpdatedAt, folder.updatedAt))
        noteDao.leaveFolder(folder.id, clock())
        folderDao.delete(folder.id)
      }
    }

    /** Vide « Supprimés récemment ». */
    suspend fun emptyTrash() {
      noteDao.getAll().filter { it.deletedAt != null }.forEach { purgeNote(it.id) }
      folderDao.getAll().filter { it.deletedAt != null }.forEach { purgeFolder(it.id) }
    }

    /** Efface ce qui est dans « Supprimés récemment » depuis plus de 30 jours (à l'ouverture). */
    suspend fun purgeExpired() {
      val now = clock()
      // the history of a note goes back 90 days at most
      versionDao.deleteOlderThan(now - VERSIONS_KEPT_MS)
      noteDao.getAll().filter { note -> note.deletedAt?.let { isTrashExpired(it, now) } == true }.forEach { purgeNote(it.id) }
      folderDao.getAll().filter { folder -> folder.deletedAt?.let { isTrashExpired(it, now) } == true }.forEach { purgeFolder(it.id) }
    }

    // survit à l'écran : le dernier enregistrement d'une note se termine même éditeur fermé
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The search of the index (FTS5): the words, their starts, "OR" and "-word". When nothing
     * matches exactly, the notes close to every word (one typing mistake, two for long words).
     * Null when the search has no word to look for, or the index can't read it: the caller then
     * searches the plain way.
     */
    suspend fun search(input: String): SearchResults? {
      val query = parseSearch(input)
      val expression = ftsExpression(query) ?: return null
      val exact = runCatching { searchDao.hits(exactSearch(expression)) }.getOrElse { return null }
      if (exact.isNotEmpty()) {
        return SearchResults(
          ids = exact.map { it.noteId }.distinct(),
          snippets = exact.mapNotNull { hit -> hit.snippet?.takeIf { it.isNotBlank() }?.let { hit.noteId to it } }.toMap(),
          fuzzy = false,
        )
      }
      val grams = trigramExpression(query.words) ?: return SearchResults(emptyList(), emptyMap(), fuzzy = true)
      val candidates = runCatching { searchDao.hits(trigramSearch(grams)) }.getOrElse { return null }.map { it.noteId }.toSet()
      val close =
        candidates.mapNotNull { id -> noteDao.get(id) }.filter { note ->
          val text = if (note.locked) note.title else note.title + "\n" + note.body
          query.groups.any { group -> fuzzyMatches(text, group) }
        }
      return SearchResults(close.map { it.id }, emptyMap(), fuzzy = true)
    }

    /**
     * Ticks the box of line [line] of the note, if it is still the box [text] not ticked (the
     * note may have changed meanwhile): false otherwise.
     */
    suspend fun checkTask(
      noteId: String,
      line: Int,
      text: String,
    ): Boolean {
      val note = noteDao.get(noteId) ?: return false
      if (note.locked) return false
      val item = checklistItems(note.body).firstOrNull { it.line == line }
      if (item == null || item.checked || item.text != text) return false
      updateNote(noteId, note.title, toggleChecklistItem(note.body, line))
      return true
    }

    /** A new note holding a text received from another app; its id. */
    suspend fun createNoteWithText(
      title: String,
      body: String,
    ): String {
      val id = createNote(folderId = null)
      updateNote(id, title.trim(), body)
      return id
    }

    /** Adds [text] at the end of the note, after an empty line. */
    suspend fun appendToNote(
      noteId: String,
      text: String,
    ) {
      val note = noteDao.get(noteId) ?: return
      val body = if (note.body.isBlank()) text else note.body.trimEnd() + "\n\n" + text
      updateNote(noteId, note.title, body)
    }

    /** Enregistre la note en quittant l'éditeur, puis l'écarte si elle est restée vide. */
    fun saveOnLeave(
      id: String,
      title: String,
      body: String,
      base: NoteContent?,
      titleBefore: String,
    ) {
      persistScope.launch {
        updateNote(id, title, body, base)
        linksFollow(id, titleBefore)
        discardIfEmpty(id)
      }
    }

    private companion object {
      const val MAX_STEP = 1_000L
    }
  }

/**
 * What the search found: [ids] best first, [snippets] the passage found per note, [fuzzy] true
 * when the notes are close to the words rather than exact.
 */
data class SearchResults(
  val ids: List<String>,
  val snippets: Map<String, String>,
  val fuzzy: Boolean,
)

/** Le titre et le texte d'une note : ce que l'éditeur enregistre, et compare pour un conflit. */
data class NoteContent(
  val title: String,
  val body: String,
)

internal fun FolderEntity.toFolder() =
  Folder(id = id, parentId = parentId, name = name, createdAt = createdAt, updatedAt = updatedAt, deletedAt = deletedAt)

internal fun NoteEntity.toNote() =
  Note(
    id = id,
    folderId = folderId,
    title = title,
    body = body,
    createdAt = createdAt,
    updatedAt = updatedAt,
    pinned = pinned,
    deletedAt = deletedAt,
    locked = locked,
    reminderAt = reminderAt,
  )

private const val VERSIONS_KEPT_MS = 90L * 24 * 60 * 60 * 1000
