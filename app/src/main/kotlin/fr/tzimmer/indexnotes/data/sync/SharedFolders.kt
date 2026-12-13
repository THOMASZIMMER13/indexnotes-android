package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.LocalRecord
import fr.tzimmer.indexnotes.domain.RemoteRecord
import fr.tzimmer.indexnotes.domain.SyncAction
import fr.tzimmer.indexnotes.domain.SyncKind
import fr.tzimmer.indexnotes.domain.planShareRemovals
import fr.tzimmer.indexnotes.domain.planSync
import fr.tzimmer.indexnotes.domain.shareKey
import fr.tzimmer.indexnotes.ui.common.Announcer
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The content of a shared folder: one Drive file holding the folder, its subfolders and notes. */
@JsonClass(generateAdapter = true)
data class SharedPayload(
  val rootId: String,
  val folders: List<FolderPayload> = emptyList(),
  val notes: List<NotePayload> = emptyList(),
)

/**
 * Shared folders. With the `drive.file` scope a person only reaches the files the app created
 * or that they picked once, so a whole shared folder lives in a single file. Its items are
 * synced through that file only, never through the personal "IndexNotes" Drive folder.
 */
@Singleton
class SharedFolders
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val envelopes: EnvelopeReader,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    private val prefs: SyncPreferences,
    private val log: AppLog,
    private val repository: NotesRepository,
    private val announcer: Announcer,
    moshi: Moshi,
  ) {
    private val adapter = moshi.adapter(SharedPayload::class.java)

    /** Syncs every shared folder; returns the keys of the items the personal sync must ignore. */
    suspend fun syncAll(
      store: RemoteStore,
      personalFiles: List<RemoteFile>,
    ): Set<String> {
      // shared from another phone of this account: the file sits in the personal Drive folder
      val mine =
        personalFiles.filter { it.properties[DriveApi.PROP_KIND] == KIND_SHARED }
      for (file in mine) {
        val rootId = file.properties[DriveApi.PROP_ID] ?: continue
        if (prefs.shares.none { it.fileId == file.id }) prefs.putShare(Share(rootId, file.id, owner = true))
      }
      val excluded = mutableSetOf<String>()
      for (share in prefs.shares) {
        try {
          sync(store, share)
          excluded += keysOf(share.folderId)
        } catch (error: DriveException) {
          if (error.code != HTTP_NOT_FOUND && error.code != HTTP_FORBIDDEN) throw error
          // the owner stopped sharing: what is on this phone stays, as ordinary folders
          makePersonal(share)
          val name = folderDao.get(share.folderId)?.name.orEmpty()
          announcer.announce(context.getString(R.string.share_ended, name))
          log.log("Partage terminé (${error.code}) : le dossier reste sur ce téléphone")
        }
      }
      return excluded
    }

    /** Puts [folderId] in a new shared file, in the personal Drive folder [rootFolderId]. */
    suspend fun create(
      store: RemoteStore,
      rootFolderId: String,
      folderId: String,
    ): Share {
      prefs.shares.firstOrNull { it.folderId == folderId }?.let { return it }
      val folders = folderDao.getAll()
      val inside = subtree(folderId, folders)
      require(prefs.shares.none { it.folderId in inside || folderId in subtree(it.folderId, folders) }) {
        context.getString(R.string.share_nested)
      }
      val root = requireNotNull(folderDao.get(folderId))
      val (localFolders, localNotes) = itemsOf(folderId)
      val payload = payloadOf(folderId, localFolders.map { it.toPayload() }, localNotes.map { it.toPayload() })
      val fileId =
        store.create(
          rootFolderId,
          "IndexNotes - ${root.name}.json",
          properties(folderId),
          adapter.toJson(payload),
        )
      val share = Share(folderId, fileId, owner = true)
      prefs.putShare(share)
      remember(share, payload)
      return share
    }

    /** Opens the shared file [fileId], once access to it has been granted in the Google picker. */
    suspend fun join(
      store: RemoteStore,
      fileId: String,
    ): String {
      val payload = read(store, fileId)
      if (prefs.shares.none { it.fileId == fileId }) {
        val share = Share(payload.rootId, fileId, owner = false)
        prefs.putShare(share)
        sync(store, share)
      }
      return folderDao.get(payload.rootId)?.name.orEmpty()
    }

    /** The owner stops sharing: the file is erased, the folders become ordinary ones again. */
    suspend fun stop(
      store: RemoteStore,
      share: Share,
    ) {
      store.delete(share.fileId)
      makePersonal(share)
    }

    /** A guest leaves: the folder is removed from this phone only. */
    suspend fun leave(share: Share) {
      val (folders, notes) = itemsOf(share.folderId)
      prefs.removeShare(share)
      notes.forEach { noteDao.delete(it.id) }
      folders.forEach { folderDao.delete(it.id) }
    }

    /** Back to the personal sync: everything is sent again to the personal Drive folder. */
    private suspend fun makePersonal(share: Share) {
      val (folders, notes) = itemsOf(share.folderId)
      prefs.removeShare(share)
      folders.forEach { folderDao.upsert(it.copy(dirty = true, syncedUpdatedAt = null)) }
      notes.forEach { noteDao.upsert(it.copy(dirty = true, syncedUpdatedAt = null)) }
    }

    private suspend fun sync(
      store: RemoteStore,
      share: Share,
    ) {
      repeat(ATTEMPTS) {
        if (trySync(store, share)) return
      }
      throw IOException("Shared folder busy")
    }

    /** One pass; false when someone else wrote the file meanwhile, so it must start over. */
    private suspend fun trySync(
      store: RemoteStore,
      share: Share,
    ): Boolean {
      val version = store.version(share.fileId)
      var payload = read(store, share.fileId)
      val known = prefs.knownItems(share.fileId)
      val purged = prefs.pendingRemoteDeletes

      var remote = recordsOf(payload, share.fileId)
      var (folders, notes) = itemsOf(share.folderId)
      var local = localRecords(folders, notes)
      val inside = local.map { shareKey(it.kind, it.id) }.toSet()
      val elsewhere =
        (folderDao.getAll().map { shareKey(SyncKind.FOLDER, it.id) } + noteDao.getAll().map { shareKey(SyncKind.NOTE, it.id) })
          .toSet() - inside

      val removals = planShareRemovals(local, remote, known, elsewhere, purged)
      removals.trashLocally.forEach { trash(it) }
      val gone = removals.trashLocally.map { shareKey(it.kind, it.id) }.toSet()
      local = local.filterNot { shareKey(it.kind, it.id) in gone }
      remote = remote.filterNot { shareKey(it.kind, it.id) in removals.dropFromFile }
      payload =
        payload.copy(
          folders = payload.folders.filterNot { shareKey(SyncKind.FOLDER, it.id) in removals.dropFromFile },
          notes = payload.notes.filterNot { shareKey(SyncKind.NOTE, it.id) in removals.dropFromFile },
        )

      val sentFolders = payload.folders.associateBy { it.id }.toMutableMap()
      val sentNotes = payload.notes.associateBy { it.id }.toMutableMap()
      val folderById = folders.associateBy { it.id }
      val noteById = notes.associateBy { it.id }
      val uploaded = mutableListOf<Pair<SyncKind, String>>()
      var changed = removals.dropFromFile.isNotEmpty()

      for (action in planSync(local, remote)) {
        when (action) {
          is SyncAction.Upload -> {
            when (action.kind) {
              SyncKind.FOLDER -> sentFolders[action.id] = folderById.getValue(action.id).toPayload()
              SyncKind.NOTE -> sentNotes[action.id] = noteById.getValue(action.id).toPayload()
            }
            uploaded += action.kind to action.id
            changed = true
          }

          is SyncAction.Download -> {
            apply(share, payload, action.kind, action.id)
          }

          is SyncAction.MarkClean -> {
            markClean(action.kind, action.id, action.updatedAt)
          }

          is SyncAction.Conflict -> {
            noteById[action.id]?.let { repository.keepConflictCopy(it) }
            apply(share, payload, action.kind, action.id)
          }
        }
      }

      val result = payloadOf(share.folderId, sentFolders.values.toList(), sentNotes.values.toList())
      if (changed) {
        if (store.version(share.fileId) != version) return false
        store.write(share.fileId, properties(share.folderId), adapter.toJson(result))
        for ((kind, id) in uploaded) {
          val updatedAt = if (kind == SyncKind.FOLDER) folderById.getValue(id).updatedAt else noteById.getValue(id).updatedAt
          markClean(kind, id, updatedAt)
        }
      }
      remember(share, result)
      return true
    }

    private suspend fun read(
      store: RemoteStore,
      fileId: String,
    ): SharedPayload {
      val json = envelopes.unwrap(store.read(fileId)) ?: throw IOException("Shared folder written by a newer version")
      return try {
        requireNotNull(adapter.fromJson(json))
      } catch (error: JsonDataException) {
        throw IOException("Not an IndexNotes shared folder", error)
      }
    }

    private suspend fun apply(
      share: Share,
      payload: SharedPayload,
      kind: SyncKind,
      id: String,
    ) {
      if (kind == SyncKind.FOLDER) {
        val folder = payload.folders.firstOrNull { it.id == id } ?: return
        // where the shared folder sits is each person's own choice
        val parentId = if (id == share.folderId) folderDao.get(id)?.parentId else folder.parentId
        folderDao.upsert(folder.toEntity().copy(parentId = parentId))
      } else {
        val note = payload.notes.firstOrNull { it.id == id } ?: return
        val folderId = note.folderId?.takeIf { folderDao.get(it) != null } ?: share.folderId
        noteDao.upsert(note.toEntity().copy(folderId = folderId))
      }
    }

    /** Removed by someone else: kept in this phone's trash, out of the shared folder. */
    private suspend fun trash(record: LocalRecord) {
      val now = System.currentTimeMillis()
      if (record.kind == SyncKind.FOLDER) {
        folderDao.get(record.id)?.let {
          folderDao.upsert(it.copy(parentId = null, deletedAt = now, updatedAt = now, dirty = true))
        }
      } else {
        noteDao.get(record.id)?.let {
          noteDao.upsert(it.copy(folderId = null, deletedAt = now, updatedAt = now, dirty = true))
        }
      }
    }

    private suspend fun markClean(
      kind: SyncKind,
      id: String,
      updatedAt: Long,
    ) {
      if (kind == SyncKind.FOLDER) folderDao.markClean(id, updatedAt) else noteDao.markClean(id, updatedAt)
    }

    private fun subtree(
      rootId: String,
      folders: List<FolderEntity>,
    ): Set<String> {
      val result = mutableSetOf(rootId)
      do {
        val more = folders.filter { it.parentId in result && it.id !in result }.map { it.id }
        result += more
      } while (more.isNotEmpty())
      return result
    }

    private suspend fun itemsOf(rootId: String): Pair<List<FolderEntity>, List<NoteEntity>> {
      val all = folderDao.getAll()
      val inside = subtree(rootId, all)
      return all.filter { it.id in inside } to noteDao.getAll().filter { it.folderId in inside }
    }

    private suspend fun keysOf(rootId: String): Set<String> {
      val (folders, notes) = itemsOf(rootId)
      return (folders.map { shareKey(SyncKind.FOLDER, it.id) } + notes.map { shareKey(SyncKind.NOTE, it.id) }).toSet()
    }

    private fun localRecords(
      folders: List<FolderEntity>,
      notes: List<NoteEntity>,
    ) = folders.map { LocalRecord(it.id, SyncKind.FOLDER, it.updatedAt, it.dirty, base = it.syncedUpdatedAt) } +
      notes.map {
        LocalRecord(
          it.id,
          SyncKind.NOTE,
          it.updatedAt,
          it.dirty,
          empty = it.title.isBlank() && it.body.isBlank(),
          base = it.syncedUpdatedAt,
        )
      }

    private fun recordsOf(
      payload: SharedPayload,
      fileId: String,
    ) = payload.folders.map { RemoteRecord(it.id, SyncKind.FOLDER, fileId, it.updatedAt) } +
      payload.notes.map { RemoteRecord(it.id, SyncKind.NOTE, fileId, it.updatedAt) }

    private fun payloadOf(
      rootId: String,
      folders: List<FolderPayload>,
      notes: List<NotePayload>,
    ) = SharedPayload(rootId, folders.map { if (it.id == rootId) it.copy(parentId = null) else it }, notes)

    private fun remember(
      share: Share,
      payload: SharedPayload,
    ) {
      prefs.setKnownItems(
        share.fileId,
        (payload.folders.map { shareKey(SyncKind.FOLDER, it.id) } + payload.notes.map { shareKey(SyncKind.NOTE, it.id) }).toSet(),
      )
    }

    private fun properties(rootId: String) =
      mapOf(
        DriveApi.PROP_APP to DriveApi.APP_MARK,
        DriveApi.PROP_KIND to KIND_SHARED,
        DriveApi.PROP_ID to rootId,
      )

    private companion object {
      const val KIND_SHARED = "shared"
      const val ATTEMPTS = 3
      const val HTTP_FORBIDDEN = 403
      const val HTTP_NOT_FOUND = 404
    }
  }
