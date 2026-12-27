package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.crypto.DeviceKeys
import fr.tzimmer.indexnotes.data.crypto.SharedCrypto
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

/** A shared file as read: its content and, when it is encrypted, the file and its key. */
private class Opened(
  val payload: SharedPayload,
  val sealed: SharedSealedFile?,
  val key: ByteArray?,
)

/** An encrypted shared folder this phone has no key for yet; [listed]: it already asked for one. */
class SharedKeyPending(
  val rootId: String,
  val listed: Boolean,
) : IOException("Waiting for the key of an encrypted shared folder")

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
    private val deviceKeys: DeviceKeys,
    moshi: Moshi,
  ) {
    private val adapter = moshi.adapter(SharedPayload::class.java)
    private val sealedAdapter = moshi.adapter(SharedSealedFile::class.java)

    /** Syncs every shared folder; returns the keys of the items the personal sync must ignore. */
    suspend fun syncAll(
      store: RemoteStore,
      personalFiles: List<RemoteFile>,
      vaultReady: Boolean,
    ): Set<String> {
      // the notes of the personal Drive, with their dates
      val personal =
        personalFiles
          .filter { it.properties[DriveApi.PROP_KIND] == "note" }
          .mapNotNull { file ->
            file.properties[DriveApi.PROP_ID]?.let {
              it to
                (file.properties[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L)
            }
          }.toMap()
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
          // the locked notes left out of the file follow the personal sync, encrypted
          val private = sync(store, share, personal, vaultReady)
          excluded += keysOf(share.folderId) - private.map { shareKey(SyncKind.NOTE, it) }.toSet()
        } catch (error: SharedKeyPending) {
          // encrypted, and no key here yet: this phone asks for it once, another one sends it
          excluded += keysOf(share.folderId)
          if (error.listed.not() && addMe(store, share.fileId)) {
            announcer.announce(context.getString(R.string.share_key_waiting, folderDao.get(share.folderId)?.name.orEmpty()))
          }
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
      // a locked note does not enter a readable file: it stays this person's own
      val (localFolders, allNotes) = itemsOf(folderId)
      val localNotes = allNotes.filterNot { it.locked }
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
      val payload =
        try {
          read(store, fileId).payload
        } catch (pending: SharedKeyPending) {
          if (prefs.shares.none { it.fileId == fileId }) prefs.putShare(Share(pending.rootId, fileId, owner = false, sealed = true))
          if (pending.listed.not()) addMe(store, fileId)
          return context.getString(R.string.share_sealed_joined)
        }
      if (prefs.shares.none { it.fileId == fileId }) {
        val share = Share(payload.rootId, fileId, owner = false)
        prefs.putShare(share)
        sync(store, share, personal = emptyMap(), vaultReady = false)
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
      // what never went in the shared file (a locked note, a text written in "lecture seule") is this person's own
      val shared = prefs.knownItems(share.fileId)
      val (theirs, mine) = notes.partition { shareKey(SyncKind.NOTE, it.id) in shared && it.dirty.not() }
      prefs.removeShare(share)
      mine.mapNotNull { it.folderId }.distinct().forEach { noteDao.leaveFolder(it, System.currentTimeMillis()) }
      theirs.forEach { noteDao.delete(it.id) }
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
      personal: Map<String, Long>,
      vaultReady: Boolean,
    ): Set<String> {
      repeat(ATTEMPTS) {
        trySync(store, share, personal, vaultReady)?.let { return it }
      }
      throw IOException("Shared folder busy")
    }

    /**
     * One pass; null when someone else wrote the file meanwhile, so it must start over. Otherwise
     * the notes of the folder that the personal sync takes care of.
     */
    private suspend fun trySync(
      store: RemoteStore,
      share: Share,
      personal: Map<String, Long>,
      vaultReady: Boolean,
    ): Set<String>? {
      val version = store.version(share.fileId)
      val opened = read(store, share.fileId)
      var payload = opened.payload
      val known = prefs.knownItems(share.fileId)
      val purged = prefs.pendingRemoteDeletes

      var remote = recordsOf(payload, share.fileId)
      val (folders, allNotes) = itemsOf(share.folderId)
      val inFile = payload.notes.associate { it.id to it.updatedAt }
      // locked on another phone of this account: its later version is in the personal Drive
      val moved =
        allNotes
          .filter { note ->
            val there = personal[note.id] ?: return@filter false
            val shared = inFile[note.id]
            if (shared != null) there > shared else shareKey(SyncKind.NOTE, note.id) in known || there > note.updatedAt
          }.map { it.id }
      val private = privateNotes(share, opened, allNotes, personal.keys) + moved
      // first the encrypted copy in the personal Drive, then out of the shared file
      val dates = allNotes.associate { it.id to it.updatedAt }
      val leaving =
        if (vaultReady) private.filter { it in inFile && (personal[it] ?: 0L) < dates.getValue(it) }.toSet() else emptySet()
      if (leaving.isNotEmpty()) prefs.sharedPending = true
      val notes = allNotes.filterNot { it.id in private }
      var local = localRecords(folders, notes)
      val inside = local.map { shareKey(it.kind, it.id) }.toSet()
      val elsewhere =
        (folderDao.getAll().map { shareKey(SyncKind.FOLDER, it.id) } + noteDao.getAll().map { shareKey(SyncKind.NOTE, it.id) })
          .toSet() - inside

      val staying = leaving.map { shareKey(SyncKind.NOTE, it) }.toSet()
      val removals = planShareRemovals(local, remote, known, elsewhere - staying, purged)
      removals.trashLocally.forEach { trash(it) }
      // a last change by someone else, in a note this person takes back
      for (note in payload.notes) {
        val mine = allNotes.firstOrNull { it.id == note.id && it.id in private } ?: continue
        if (shareKey(SyncKind.NOTE, note.id) in removals.dropFromFile && note.body != mine.body) repository.keepVersion(note.toEntity())
      }
      val gone = removals.trashLocally.map { shareKey(it.kind, it.id) }.toSet()
      local = local.filterNot { shareKey(it.kind, it.id) in gone }
      remote = remote.filterNot { shareKey(it.kind, it.id) in removals.dropFromFile || (it.kind == SyncKind.NOTE && it.id in private) }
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

      // what comes from the file is written only if the item has not changed here meanwhile
      val folderDates = folderDao.getAll().associate { shareKey(SyncKind.FOLDER, it.id) to it.updatedAt }
      val localDates = folderDates + noteDao.getAll().associate { shareKey(SyncKind.NOTE, it.id) to it.updatedAt }
      val expectedOf = { action: SyncAction -> localDates[shareKey(action.kind, action.id)] }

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
            apply(share, payload, action.kind, action.id, expectedOf(action))
          }

          is SyncAction.MarkClean -> {
            markClean(action.kind, action.id, action.updatedAt)
          }

          is SyncAction.Conflict -> {
            val theirs = sentNotes[action.id]
            noteById[action.id]?.let { mine ->
              if (theirs?.title != mine.title || theirs.body != mine.body) repository.keepConflictCopy(mine)
            }
            apply(share, payload, action.kind, action.id, expectedOf(action))
          }
        }
      }

      val result = payloadOf(share.folderId, sentFolders.values.toList(), sentNotes.values.toList())
      // "lecture seule": what changed here stays on this phone
      val canEdit = (store as? SyncStore)?.canEdit(share.fileId) ?: true
      updateFlags(share, readOnly = canEdit.not(), sealed = opened.sealed != null)
      val sealed = opened.sealed
      var members = sealed?.members
      if (sealed != null && canEdit && sealed.members.any { it.waiting(sealed.keyVersion) }) {
        val wrapped = wrapWaiting(sealed.members, requireNotNull(opened.key), sealed.keyVersion, allowedEmails(store, share))
        if (wrapped != sealed.members) {
          members = wrapped
          changed = true
        }
      }
      if (changed && canEdit) {
        if (store.version(share.fileId) != version) return null
        val text = adapter.toJson(result)
        val content =
          if (sealed == null) {
            text
          } else {
            sealedAdapter.toJson(
              sealed.copy(members = requireNotNull(members), payload = SharedCrypto.seal(requireNotNull(opened.key), sealed.rootId, text)),
            )
          }
        store.write(share.fileId, properties(share.folderId), content)
        for ((kind, id) in uploaded) {
          val updatedAt = if (kind == SyncKind.FOLDER) folderById.getValue(id).updatedAt else noteById.getValue(id).updatedAt
          markClean(kind, id, updatedAt)
        }
      }
      remember(share, if (canEdit) result else payload)
      return private
    }

    /**
     * The locked notes that must not be in the shared file, readable by Google: everyone's own
     * lock takes the note out of a folder that is not encrypted. One already locked in the file
     * by an earlier version is taken out by the owner of the folder only.
     */
    private fun privateNotes(
      share: Share,
      opened: Opened,
      notes: List<NoteEntity>,
      personal: Set<String>,
    ): Set<String> {
      if (opened.sealed != null) return emptySet()
      val inFile = opened.payload.notes.associateBy { it.id }
      return notes
        .filter { note ->
          val shared = inFile[note.id]
          // unlocked since on another phone of this account, which put it back in the shared file
          val back = shared != null && shared.locked.not() && note.dirty.not() && shared.updatedAt > note.updatedAt && note.id !in personal
          note.locked && back.not() && (share.owner || shared?.locked != true)
        }.map { it.id }
        .toSet()
    }

    private suspend fun read(
      store: RemoteStore,
      fileId: String,
    ): Opened {
      val raw = store.read(fileId)
      if (raw.startsWith(SEALED_START)) return openSealed(raw)
      val json = envelopes.unwrap(raw) ?: throw IOException("Shared folder written by a newer version")
      return Opened(parse(json), null, null)
    }

    private fun parse(json: String): SharedPayload =
      try {
        requireNotNull(adapter.fromJson(json))
      } catch (error: JsonDataException) {
        throw IOException("Not an IndexNotes shared folder", error)
      }

    /** An encrypted shared folder, opened with the key wrapped for this phone. */
    private fun openSealed(raw: String): Opened {
      val file =
        try {
          sealedAdapter.fromJson(raw)
        } catch (error: JsonDataException) {
          null
        } ?: throw IOException("Encrypted shared folder unreadable")
      val pair = deviceKeys.keyPair()
      val mine = SharedCrypto.encode(pair.publicKey)
      val me = file.members.firstOrNull { it.device == deviceKeys.deviceId && it.publicKey == mine }
      val key =
        me
          ?.takeIf { it.waiting(file.keyVersion).not() }
          ?.wrapped
          ?.let { SharedCrypto.unwrap(pair, it) }
          ?: throw SharedKeyPending(file.rootId, listed = me != null)
      val json = SharedCrypto.open(key, file.rootId, file.payload) ?: throw IOException("Encrypted shared folder damaged")
      return Opened(parse(json), file, key)
    }

    /** This phone asks for the key: its public key goes in the file, waiting for another device. */
    private suspend fun addMe(
      store: RemoteStore,
      fileId: String,
    ): Boolean {
      val drive = store as? SyncStore ?: return false
      val email = accountEmail(drive) ?: return false
      repeat(ATTEMPTS) {
        val version = store.version(fileId)
        val file = runCatching { sealedAdapter.fromJson(store.read(fileId)) }.getOrNull() ?: return false
        val pair = deviceKeys.keyPair()
        val me = SharedMember(deviceKeys.deviceId, email, SharedCrypto.encode(pair.publicKey))
        val members = file.members.filterNot { it.device == me.device } + me
        if (store.version(fileId) != version) return@repeat
        try {
          store.write(fileId, properties(file.rootId), sealedAdapter.toJson(file.copy(members = members)))
        } catch (error: DriveException) {
          if (error.code != HTTP_FORBIDDEN) throw error
          // read only: this phone cannot ask for the key itself
          announcer.announce(context.getString(R.string.share_sealed_read_only))
          return false
        }
        return true
      }
      return false
    }

    /** The owner encrypts a shared folder: a new folder key, given first to this phone. */
    suspend fun encrypt(
      store: RemoteStore,
      share: Share,
    ) {
      val drive = store as? SyncStore ?: throw IOException("Google Drive needed")
      val email = accountEmail(drive) ?: throw IOException("Google account unknown")
      repeat(ATTEMPTS) {
        val version = store.version(share.fileId)
        val opened = read(store, share.fileId)
        if (opened.sealed != null) return
        val key = SharedCrypto.newFolderKey()
        val pair = deviceKeys.keyPair()
        val me =
          SharedMember(
            deviceKeys.deviceId,
            email,
            SharedCrypto.encode(pair.publicKey),
            requireNotNull(SharedCrypto.wrapFor(pair.publicKey, key)),
            1,
          )
        val file =
          SharedSealedFile(
            rootId = share.folderId,
            keyVersion = 1,
            members = listOf(me),
            payload = SharedCrypto.seal(key, share.folderId, adapter.toJson(opened.payload)),
          )
        if (store.version(share.fileId) != version) return@repeat
        store.write(share.fileId, properties(share.folderId), sealedAdapter.toJson(file))
        updateFlags(share, readOnly = false, sealed = true)
        return
      }
      throw IOException("Shared folder busy")
    }

    /** After someone lost access to an encrypted folder: a new key, for the others only. */
    suspend fun rotateKey(
      store: RemoteStore,
      share: Share,
      removedEmail: String,
    ) {
      repeat(ATTEMPTS) {
        val version = store.version(share.fileId)
        val opened = read(store, share.fileId)
        val sealed = opened.sealed ?: return
        val newKey = SharedCrypto.newFolderKey()
        val newVersion = sealed.keyVersion + 1
        val file =
          sealed.copy(
            keyVersion = newVersion,
            members = rotateMembers(sealed.members, removedEmail, newKey, newVersion),
            payload = SharedCrypto.seal(newKey, sealed.rootId, adapter.toJson(opened.payload)),
          )
        if (store.version(share.fileId) != version) return@repeat
        store.write(share.fileId, properties(share.folderId), sealedAdapter.toJson(file))
        return
      }
      throw IOException("Shared folder busy")
    }

    private fun updateFlags(
      share: Share,
      readOnly: Boolean,
      sealed: Boolean,
    ) {
      val current = prefs.shares.firstOrNull { it.fileId == share.fileId } ?: share
      if (current.readOnly != readOnly || current.sealed != sealed) prefs.putShare(current.copy(readOnly = readOnly, sealed = sealed))
    }

    private suspend fun accountEmail(drive: SyncStore): String? =
      prefs.accountEmail ?: drive.accountEmail()?.also { prefs.accountEmail = it }

    /** The people the folder is shared with, owner included: only their devices receive the key. */
    private suspend fun allowedEmails(
      store: RemoteStore,
      share: Share,
    ): Set<String> {
      val people =
        try {
          (store as? SharingStore)?.permissions(share.fileId).orEmpty()
        } catch (error: DriveException) {
          emptyList()
        }
      val mine = (store as? SyncStore)?.let { accountEmail(it) }
      return (people.mapNotNull { it.emailAddress } + listOfNotNull(mine)).map { it.lowercase() }.toSet()
    }

    private suspend fun apply(
      share: Share,
      payload: SharedPayload,
      kind: SyncKind,
      id: String,
      expected: Long?,
    ) {
      if (kind == SyncKind.FOLDER) {
        val folder = payload.folders.firstOrNull { it.id == id } ?: return
        // where the shared folder sits is each person's own choice
        val parentId = if (id == share.folderId) folderDao.get(id)?.parentId else folder.parentId
        folderDao.replaceIfUnchanged(folder.toEntity().copy(parentId = parentId), expected)
      } else {
        val note = payload.notes.firstOrNull { it.id == id } ?: return
        val folderId = note.folderId?.takeIf { folderDao.get(it) != null } ?: share.folderId
        noteDao.replaceIfUnchanged(note.toEntity().copy(folderId = folderId), expected)
      }
    }

    /** Removed by someone else: kept in this phone's trash, out of the shared folder. */
    private suspend fun trash(record: LocalRecord) {
      val now = System.currentTimeMillis()
      if (record.kind == SyncKind.FOLDER) {
        folderDao.get(record.id)?.let {
          folderDao.upsert(it.copy(parentId = null, deletedAt = now, updatedAt = maxOf(now, it.updatedAt + 1), dirty = true))
        }
      } else {
        noteDao.get(record.id)?.let {
          noteDao.upsert(it.copy(folderId = null, deletedAt = now, updatedAt = maxOf(now, it.updatedAt + 1), dirty = true))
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
      val SEALED_START = "{\"format\":$ENVELOPE_FORMAT,\"kind\":\"$SEALED_SHARE_KIND\""
      const val ATTEMPTS = 3
      const val HTTP_FORBIDDEN = 403
      const val HTTP_NOT_FOUND = 404
    }
  }
