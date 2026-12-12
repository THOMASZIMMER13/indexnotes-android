package fr.tzimmer.indexnotes.data.repository

import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.domain.Folder
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.folderWithDescendants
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
  ) {
    // une horloge que les tests peuvent fixer
    internal var clock: () -> Long = System::currentTimeMillis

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
      folderDao.upsert(folder.copy(name = name.trim(), updatedAt = clock(), dirty = true))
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
      folderDao.upsert(folder.copy(parentId = parentId, updatedAt = clock(), dirty = true))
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

    suspend fun updateNote(
      id: String,
      title: String,
      body: String,
    ) {
      val note = noteDao.get(id) ?: return
      if (note.title == title && note.body == body) return
      noteDao.upsert(note.copy(title = title, body = body, updatedAt = clock(), dirty = true))
    }

    suspend fun moveNote(
      id: String,
      folderId: String?,
    ) {
      val note = noteDao.get(id) ?: return
      noteDao.upsert(note.copy(folderId = folderId, updatedAt = clock(), dirty = true))
    }

    suspend fun setPinned(
      id: String,
      pinned: Boolean,
    ) {
      val note = noteDao.get(id) ?: return
      noteDao.upsert(note.copy(pinned = pinned, updatedAt = clock(), dirty = true))
    }

    suspend fun deleteNote(id: String) = noteDao.moveToTrash(id, clock())

    /** Une note restée vide (ni titre ni texte) quand on quitte l'éditeur n'est pas gardée. */
    suspend fun discardIfEmpty(id: String) {
      val note = noteDao.get(id) ?: return
      if (note.title.isBlank() && note.body.isBlank()) noteDao.delete(id)
    }

    // survit à l'écran : le dernier enregistrement d'une note se termine même éditeur fermé
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Enregistre la note en quittant l'éditeur, puis l'écarte si elle est restée vide. */
    fun saveOnLeave(
      id: String,
      title: String,
      body: String,
    ) {
      persistScope.launch {
        updateNote(id, title, body)
        discardIfEmpty(id)
      }
    }
  }

internal fun FolderEntity.toFolder() = Folder(id = id, parentId = parentId, name = name, createdAt = createdAt, updatedAt = updatedAt)

internal fun NoteEntity.toNote() =
  Note(id = id, folderId = folderId, title = title, body = body, createdAt = createdAt, updatedAt = updatedAt, pinned = pinned)
