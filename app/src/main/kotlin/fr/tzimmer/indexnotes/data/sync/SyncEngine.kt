package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.AttachmentEntity
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.local.SyncStateDao
import fr.tzimmer.indexnotes.data.local.SyncStateEntity
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.Burial
import fr.tzimmer.indexnotes.domain.LocalAttachment
import fr.tzimmer.indexnotes.domain.LocalRecord
import fr.tzimmer.indexnotes.domain.PurgeCandidate
import fr.tzimmer.indexnotes.domain.RemoteAttachment
import fr.tzimmer.indexnotes.domain.RemoteRecord
import fr.tzimmer.indexnotes.domain.SyncAction
import fr.tzimmer.indexnotes.domain.SyncKind
import fr.tzimmer.indexnotes.domain.TOMBSTONE_DAYS
import fr.tzimmer.indexnotes.domain.Tombstone
import fr.tzimmer.indexnotes.domain.merge3
import fr.tzimmer.indexnotes.domain.planAttachments
import fr.tzimmer.indexnotes.domain.planPurges
import fr.tzimmer.indexnotes.domain.planSync
import fr.tzimmer.indexnotes.domain.shareKey
import fr.tzimmer.indexnotes.domain.shortName
import fr.tzimmer.indexnotes.ui.common.Announcer
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** Ce qu'une synchronisation a transféré, pour le journal. */
data class SyncSummary(
  val uploaded: Int,
  val downloaded: Int,
  val deleted: Int,
  val conflicts: Int,
)

/**
 * One sync between this phone and its remote store, from start to end. [DriveSyncManager] says
 * when to run it, with which account, and one at a time.
 *
 * The rule that protects the notes: something missing from the store is sent again, never
 * deleted here. Only a tombstone, written by a device where the user deleted it, deletes.
 */
@Singleton
class SyncEngine
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    private val prefs: SyncPreferences,
    private val log: AppLog,
    private val repository: NotesRepository,
    private val announcer: Announcer,
    private val sharedFolders: SharedFolders,
    private val vault: NoteVault,
    private val envelopes: EnvelopeReader,
    private val syncStates: SyncStateDao,
    private val attachmentDao: AttachmentDao,
    private val attachmentStore: AttachmentStore,
    moshi: Moshi,
  ) {
    private val folderAdapter = moshi.adapter(FolderPayload::class.java)
    private val noteAdapter = moshi.adapter(NotePayload::class.java)

    // a clock the tests can set
    internal var clock: () -> Long = System::currentTimeMillis

    // locked notes not sent or not readable in this sync: no vault key on this phone
    private var waitingLocked = 0

    private var foldersOnDrive = emptySet<String>()
    private var forkedFiles = emptySet<String>()

    @Volatile private var checkRequested = false

    /** The next sync also compares every file with what this phone last sent or received. */
    fun requestCheck() {
      checkRequested = true
    }

    /** [full]: false to stop after one small request when nothing changed anywhere. */
    suspend fun run(
      store: SyncStore,
      full: Boolean = true,
    ): SyncSummary {
      // nothing changed here nor on Drive (but this app's own writes): one small request
      if (full.not() && nothingToDo(store)) return SyncSummary(0, 0, 0, 0)
      noticeAccount(store)
      val startToken = optional { store.startPageToken() }
      val root = store.root()

      val files = store.list(root)
      waitingLocked = 0
      syncVault(store, root, files)
      // shared folders first: their items are then left out of the personal sync
      prefs.sharedPending = false
      // shared folders live on Google Drive: elsewhere, their notes are synced like the others
      val shared = if (store.sharing) sharedFolders.syncAll(store, files, vault.hasKey()) else emptySet()
      val now = clock()

      val erased = applyPurges(store, root, files, shared, now)
      val (folders, notes) = snapshot()
      val withFiles =
        attachmentDao
          .getAll()
          .filter { it.deletedAt == null }
          .map { it.noteId }
          .toSet()
      val plan = planSync(localRecords(folders, notes, withFiles).filterNot { shareKey(it.kind, it.id) in shared }, erased.live)
      forkedFiles = files.filter { it.properties[PROP_FORKED] == "1" }.map { it.id }.toSet()
      foldersOnDrive =
        erased.live
          .filter { it.kind == SyncKind.FOLDER }
          .map { it.id }
          .toSet()
      var merged = 0
      var conflicts = 0
      for (action in plan) {
        when (action) {
          is SyncAction.Upload -> {
            if (action.overOlder && action.kind == SyncKind.NOTE) keepReplaced(store, action, notes.getValue(action.id))
            upload(store, root, action, folders, notes)
          }

          is SyncAction.Download -> {
            val expected = if (action.kind == SyncKind.FOLDER) folders[action.id]?.updatedAt else notes[action.id]?.updatedAt
            fetch(store, action.kind, action.fileId)?.let { receive(it, action.fileId, expected) }
          }

          is SyncAction.MarkClean -> {
            markClean(action.kind, action.id, action.updatedAt)
          }

          is SyncAction.Conflict -> {
            when (resolve(store, root, action, folders, notes)) {
              Resolution.MERGED -> merged++
              Resolution.COPIED -> conflicts++
              Resolution.SAME, Resolution.UNREADABLE -> Unit
            }
          }
        }
      }
      if (conflicts > 0) announcer.announce(context.resources.getQuantityString(R.plurals.sync_conflicts, conflicts, conflicts))
      if (merged > 0) announcer.announce(context.resources.getQuantityString(R.plurals.sync_merged, merged, merged))
      syncAttachments(store, root, files, shared, now)
      vault.setWaiting(waitingLocked)
      if (checkRequested) {
        checkRequested = false
        checkFiles(store, root)
      }
      prefs.changesToken = startToken
      return SyncSummary(
        uploaded = plan.count { it is SyncAction.Upload },
        downloaded = plan.count { it is SyncAction.Download },
        deleted = erased.deleted,
        conflicts = conflicts,
      )
    }

    private suspend fun snapshot() = folderDao.getAll().associateBy { it.id } to noteDao.getAll().associateBy { it.id }

    private fun localRecords(
      folders: Map<String, FolderEntity>,
      notes: Map<String, NoteEntity>,
      withFiles: Set<String>,
    ) = folders.values.map { LocalRecord(it.id, SyncKind.FOLDER, it.updatedAt, it.dirty, base = it.syncedUpdatedAt) } +
      notes.values.map {
        LocalRecord(
          it.id,
          SyncKind.NOTE,
          it.updatedAt,
          it.dirty,
          empty = it.title.isBlank() && it.body.isBlank() && it.id !in withFiles,
          base = it.syncedUpdatedAt,
        )
      }

    /** A request the sync can do without: null when Drive refuses it (not when the token expired). */
    private suspend fun <T> optional(request: suspend () -> T): T? =
      try {
        request()
      } catch (error: DriveException) {
        if (error.code == HTTP_UNAUTHORIZED) throw error
        null
      }

    /**
     * Another Google account than last time: what was known of the first one's Drive (versions
     * received, files sent, vault key uploaded) says nothing of this one. Forgotten, so that each
     * item is compared afresh, the most recent version winning; nothing is deleted.
     */
    private suspend fun noticeAccount(store: SyncStore) {
      if (prefs.syncedAccount != null && prefs.accountToCheck.not()) return
      val account = optional { store.accountEmail() } ?: return
      val previous = prefs.syncedAccount
      if (previous != null && previous.equals(account, ignoreCase = true).not()) {
        noteDao.forgetSync()
        folderDao.forgetSync()
        syncStates.deleteAll()
        vault.forgetUpload()
        prefs.changesToken = null
        log.log("Synchronisation : autre compte Google, tout est comparé à nouveau")
      }
      prefs.syncedAccount = account
      prefs.accountToCheck = false
    }

    private class Purged(
      val live: List<RemoteRecord>,
      val deleted: Int,
    )

    /** Deletions for good, made here (told to Drive) or elsewhere (applied here). */
    private suspend fun applyPurges(
      store: SyncStore,
      root: String,
      files: List<RemoteFile>,
      shared: Set<String>,
      now: Long,
    ): Purged {
      val (folders, notes) = snapshot()
      val remote =
        files.mapNotNull { file ->
          val kind = file.properties[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: return@mapNotNull null
          val id = file.properties[DriveApi.PROP_ID] ?: return@mapNotNull null
          RemoteRecord(id, kind, file.id, file.properties[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L)
        }
      // these live in their shared file: their personal copy goes, without a tombstone
      val (moved, personal) = remote.partition { shareKey(it.kind, it.id) in shared }
      moved.forEach { store.delete(it.fileId) }

      val attached = attachmentDao.getAll()
      val unsent = attached.filter { it.remoteId == null && it.deletedAt == null }.map { it.noteId }.toSet()
      val tombstones = tombstonesOf(files)
      // notes that received a file from another device, still unknown here
      val known = attached.map { ATTACHMENT_KEY + it.id }.toSet() + tombstones.map { it.key }
      val touched =
        files
          .filter { it.properties[DriveApi.PROP_KIND] == KIND_ATTACHMENT && ATTACHMENT_KEY + it.properties[DriveApi.PROP_ID] !in known }
          .mapNotNull { file -> file.properties[PROP_NOTE]?.let { shareKey(SyncKind.NOTE, it) } }
          .toSet()
      val local =
        (
          folders.values.map {
            PurgeCandidate(shareKey(SyncKind.FOLDER, it.id), SyncKind.FOLDER, it.updatedAt, it.dirty, it.deletedAt != null)
          } +
            notes.values.map {
              PurgeCandidate(shareKey(SyncKind.NOTE, it.id), SyncKind.NOTE, it.updatedAt, it.dirty || it.id in unsent, it.deletedAt != null)
            }
        ).filterNot { it.key in shared }
      val parents = folders.values.filter { it.deletedAt == null }.mapNotNull { it.parentId }
      val holders = notes.values.filter { it.deletedAt == null }.mapNotNull { it.folderId }
      val active = (parents + holders).map { shareKey(SyncKind.FOLDER, it) }.toSet()
      val pending = prefs.pendingPurges
      val plan = planPurges(pending, tombstones.filterNot { it.key.startsWith(ATTACHMENT_KEY) }, personal, local, active, touched, now)

      // the tombstone first: interrupted in between, the file it replaces goes at the next sync
      plan.bury.forEach { (key, burial) -> bury(store, root, key, burial) }
      plan.eraseFiles.forEach { store.delete(it) }
      prefs.removePendingPurges(pending.keys)

      plan.eraseHere.filter { it.startsWith(NOTE_KEY) }.forEach { key ->
        val id = key.removePrefix(NOTE_KEY)
        repository.erasePurgedNote(id, notes.getValue(id).updatedAt)
        syncStates.delete(nameOf(SyncKind.NOTE), key.removePrefix(NOTE_KEY))
      }
      plan.eraseHere.filter { it.startsWith(FOLDER_KEY) }.forEach { key ->
        noteDao.leaveFolder(key.removePrefix(FOLDER_KEY), now)
        folderDao.delete(key.removePrefix(FOLDER_KEY))
        syncStates.delete(nameOf(SyncKind.FOLDER), key.removePrefix(FOLDER_KEY))
      }
      plan.keepHere.forEach { (key, at) ->
        if (key.startsWith(NOTE_KEY)) noteDao.keep(key.removePrefix(NOTE_KEY), at) else folderDao.keep(key.removePrefix(FOLDER_KEY), at)
      }
      if (plan.eraseHere.isNotEmpty()) log.log("Synchronisation : ${plan.eraseHere.size} éléments supprimés sur un autre appareil")
      return Purged(plan.live, plan.bury.size)
    }

    private fun tombstonesOf(files: List<RemoteFile>): List<Tombstone> =
      files.filter { it.properties[DriveApi.PROP_KIND] == KIND_PURGED }.mapNotNull { file ->
        val key = file.properties[DriveApi.PROP_ID] ?: return@mapNotNull null
        Tombstone(
          key,
          file.id,
          file.properties[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L,
          file.properties[PROP_VERSION]?.toLongOrNull(),
        )
      }

    /** "Deleted for good", for the other devices: the id and the moment, nothing of the content. */
    private suspend fun bury(
      store: SyncStore,
      root: String,
      key: String,
      burial: Burial,
    ) {
      val properties =
        mutableMapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to KIND_PURGED,
          DriveApi.PROP_ID to key,
          DriveApi.PROP_UPDATED to burial.at.toString(),
        )
      burial.version?.let { properties[PROP_VERSION] = it.toString() }
      store.create(root, "supprime-${key.replace(':', '-')}.json", properties, "{}")
    }

    private suspend fun upload(
      store: SyncStore,
      root: String,
      action: SyncAction.Upload,
      folders: Map<String, FolderEntity>,
      notes: Map<String, NoteEntity>,
    ) {
      val note = if (action.kind == SyncKind.NOTE) notes.getValue(action.id) else null
      // a locked note only leaves the phone encrypted: without the key, it waits here
      if (note != null && note.locked && vault.hasKey().not()) {
        waitingLocked++
        return
      }
      val (json, updatedAt) =
        when {
          note == null -> {
            folders.getValue(action.id).let { folderAdapter.toJson(it.toPayload()) to it.updatedAt }
          }

          note.locked && prefs.writeFormat2.not() -> {
            val sealed = note.toPayload().let { it.copy(body = vault.encrypt(it.id, it.body), encrypted = true) }
            noteAdapter.toJson(sealed) to note.updatedAt
          }

          else -> {
            noteAdapter.toJson(note.toPayload()) to note.updatedAt
          }
        }
      // format 2: the item in an envelope; a locked note is sealed whole, its title included
      val content =
        if (prefs.writeFormat2) {
          val sealed = note?.locked == true
          val payload = if (sealed) vault.encrypt(action.id, json) else json
          envelopes.write(
            SyncEnvelope(
              format = ENVELOPE_FORMAT,
              kind = nameOf(action.kind),
              id = action.id,
              updatedAt = updatedAt,
              sha256 = sha256Hex(payload),
              enc = if (sealed) EnvelopeEncryption(VAULT_ALG, VAULT_KEY_ID) else null,
              payload = payload,
            ),
          )
        } else {
          json
        }
      val properties =
        mapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to nameOf(action.kind),
          DriveApi.PROP_ID to action.id,
          DriveApi.PROP_UPDATED to updatedAt.toString(),
          // a change not sent yet, put in an emptied Drive: other devices may know a later text
          PROP_FORKED to if (action.fileId == null && note != null && note.dirty && note.syncedUpdatedAt != null) "1" else "0",
        )
      val fileId = action.fileId
      val name = "${nameOf(action.kind)}-${action.id}.json"
      // noted before the first upload: if its answer is lost, the file is recognized next time
      if (fileId == null) {
        if (note == null && folders.getValue(action.id).syncedUpdatedAt == null) folderDao.firstSend(action.id, updatedAt)
        if (note != null && note.syncedUpdatedAt == null) {
          remember(action.kind, action.id, null, content, note.body)
          noteDao.firstSend(action.id, updatedAt)
        }
      }
      val remoteId =
        when {
          fileId == null -> {
            store.create(root, name, properties, content)
          }

          // a locked note goes to a new file: Drive keeps no earlier, readable version of it
          note?.locked == true -> {
            store.create(root, name, properties, content).also { store.delete(fileId) }
          }

          else -> {
            store.write(fileId, properties, content)
            fileId
          }
        }
      markClean(action.kind, action.id, updatedAt)
      remember(action.kind, action.id, remoteId, content, note?.body)
    }

    /** An item received from Drive, readable. */
    private class Incoming(
      val raw: String,
      val folder: FolderPayload? = null,
      val note: NotePayload? = null,
    )

    private suspend fun fetch(
      store: SyncStore,
      kind: SyncKind,
      fileId: String,
    ): Incoming? {
      val raw = store.read(fileId)
      val json =
        envelopes.unwrap(raw) { id, sealed ->
          // another device writes the new Drive format: this one does too, unless it was turned off here
          if (prefs.format2Chosen.not()) prefs.adoptFormat2()
          vault.decrypt(id, sealed)
        } ?: run {
          if (envelopes.isSealed(raw)) {
            // sealed with the vault key, which this phone does not have yet
            waitingLocked++
            return null
          }
          // a newer format, written by a later version of IndexNotes: left as it is
          log.log("Synchronisation : fichier d'un format plus récent ignoré ($fileId)")
          return null
        }
      return try {
        when (kind) {
          SyncKind.FOLDER -> folderAdapter.fromJson(json)?.let { Incoming(raw, folder = it) }
          SyncKind.NOTE -> noteAdapter.fromJson(json)?.let { readable(it) }?.let { Incoming(raw, note = it) }
        }
      } catch (error: JsonDataException) {
        // un fichier abîmé sur Drive n'arrête pas la synchronisation de tout le reste
        log.log("Synchronisation : fichier Drive illisible ignoré ($fileId)")
        null
      } catch (error: JsonEncodingException) {
        log.log("Synchronisation : fichier Drive illisible ignoré ($fileId)")
        null
      }
    }

    /**
     * Writes what came from Drive, if the item is still as the sync found it ([expected]: its
     * date then). Changed in the meantime by the user, it is left alone: the next sync sees both
     * changes and merges them.
     */
    private suspend fun receive(
      incoming: Incoming,
      fileId: String,
      expected: Long?,
    ) {
      incoming.folder?.let { payload ->
        if (folderDao.replaceIfUnchanged(payload.toEntity(), expected)) remember(SyncKind.FOLDER, payload.id, fileId, incoming.raw, null)
      }
      incoming.note?.let { payload ->
        // une note dont le dossier n'est pas (encore) là reste visible, sans dossier
        val folderId = payload.folderId?.takeIf { folderDao.get(it) != null }
        val before = noteDao.get(payload.id)
        val known = syncStates.get(nameOf(SyncKind.NOTE), payload.id, PROVIDER_DRIVE)?.remoteId
        // its folder no longer exists anywhere: at the top level, on every device
        val lost = payload.folderId != null && folderId == null && payload.folderId !in foldersOnDrive
        val received = payload.toEntity().copy(folderId = folderId)
        if (noteDao.replaceIfUnchanged(if (lost) received.copy(updatedAt = received.updatedAt + 1, dirty = true) else received, expected)) {
          // not the file this phone knew (Drive emptied then refilled, another account): the two
          // texts may not come from one another, the one replaced stays in the versions
          if (before != null && known != fileId && (before.title != payload.title || before.body != payload.body)) {
            repository.keepVersion(before)
          }
          remember(SyncKind.NOTE, payload.id, fileId, incoming.raw, payload.body)
        }
      }
    }

    /**
     * The text of a late device is about to be replaced on Drive: it goes to the versions of the
     * note, or in a copy "(conflit)" when it holds a change that no one else has.
     */
    private suspend fun keepReplaced(
      store: SyncStore,
      action: SyncAction.Upload,
      local: NoteEntity,
    ) {
      val remote = fetch(store, SyncKind.NOTE, requireNotNull(action.fileId))?.note ?: return
      if (remote.title == local.title && remote.body == local.body) return
      if (action.fileId in forkedFiles) repository.keepConflictCopy(remote.toEntity()) else repository.keepVersion(remote.toEntity())
    }

    private enum class Resolution {
      MERGED,
      COPIED,
      SAME,
      UNREADABLE,
    }

    /**
     * A note changed on this phone and on another device. The same text on both sides: the most
     * recent one wins (pinned, moved…). Different lines changed: both changes are kept in the
     * note. Otherwise Drive's version becomes the note and this phone's is kept as a copy
     * "(conflit)". When Drive's version cannot be read yet, nothing is touched.
     */
    private suspend fun resolve(
      store: SyncStore,
      root: String,
      action: SyncAction.Conflict,
      folders: Map<String, FolderEntity>,
      notes: Map<String, NoteEntity>,
    ): Resolution {
      val local = notes.getValue(action.id)
      val incoming = fetch(store, SyncKind.NOTE, action.fileId) ?: return Resolution.UNREADABLE
      val remote = incoming.note ?: return Resolution.UNREADABLE

      if (remote.title == local.title && remote.body == local.body) {
        if (local.updatedAt > remote.updatedAt) {
          upload(store, root, SyncAction.Upload(action.id, SyncKind.NOTE, action.fileId), folders, notes)
        } else {
          receive(incoming, action.fileId, local.updatedAt)
        }
        return Resolution.SAME
      }

      val merged = mergedNote(local, remote, action.fileId)
      if (merged != null) {
        if (noteDao.replaceIfUnchanged(merged, local.updatedAt)) {
          upload(store, root, SyncAction.Upload(action.id, SyncKind.NOTE, action.fileId), folders, notes + (action.id to merged))
          log.log("Note modifiée sur deux appareils : les deux modifications sont fusionnées")
        }
        return Resolution.MERGED
      }

      // la version du téléphone est gardée en copie « (conflit) », puis celle de Drive arrive
      repository.keepConflictCopy(local)
      receive(incoming, action.fileId, local.updatedAt)
      log.log("Conflit : une note modifiée sur deux appareils, les deux versions sont gardées")
      return Resolution.COPIED
    }

    /** Both changes in one note, when they touch different lines and nothing else differs. */
    private suspend fun mergedNote(
      local: NoteEntity,
      remote: NotePayload,
      fileId: String,
    ): NoteEntity? {
      if (local.locked || local.deletedAt != null || remote.locked || remote.deletedAt != null) return null
      if (remote.title != local.title || remote.folderId != local.folderId) return null
      // the text both sides started from; not after Drive was emptied and refilled
      val state = syncStates.get(nameOf(SyncKind.NOTE), local.id, PROVIDER_DRIVE) ?: return null
      if (state.remoteId != null && state.remoteId != fileId) return null
      val base = state.baseBody ?: return null
      val body = merge3(base, local.body, remote.body) ?: return null
      return local.copy(
        body = body,
        updatedAt = maxOf(local.updatedAt, remote.updatedAt) + 1,
        dirty = true,
        syncedUpdatedAt = remote.updatedAt,
      )
    }

    private suspend fun checkFiles(
      store: SyncStore,
      root: String,
    ) {
      var checked = 0
      val changed = mutableListOf<Pair<SyncKind, String>>()
      for (file in store.list(root)) {
        val kind = file.properties[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: continue
        val id = file.properties[DriveApi.PROP_ID] ?: continue
        val state = syncStates.get(nameOf(kind), id, PROVIDER_DRIVE) ?: continue
        if (state.remoteId != file.id) continue
        // Drive gives the SHA-256 of its files, a WebDAV server does not: the file is read
        val remoteHash = file.sha256 ?: sha256Hex(store.read(file.id))
        checked++
        if (remoteHash.equals(state.contentHash, ignoreCase = true).not()) changed += kind to id
      }
      for ((kind, id) in changed) {
        when (kind) {
          SyncKind.FOLDER -> folderDao.get(id)?.let { folderDao.upsert(it.copy(dirty = true)) }
          SyncKind.NOTE -> noteDao.get(id)?.let { noteDao.upsert(it.copy(dirty = true)) }
        }
      }
      log.log("Vérification : $checked fichiers comparés, ${changed.size} modifiés hors d'IndexNotes")
      announcer.announce(
        if (changed.isEmpty()) {
          context.resources.getQuantityString(R.plurals.integrity_ok, checked, checked)
        } else {
          context.getString(R.string.integrity_repaired, checked, changed.size)
        },
      )
      // the changed files are sent again now
      if (changed.isNotEmpty()) run(store)
    }

    /**
     * True when nothing waits to be sent and Drive's list of changes holds only what this phone
     * wrote itself (same file, same SHA-256): the whole folder need not be read again.
     */
    private suspend fun nothingToDo(store: SyncStore): Boolean {
      val token = prefs.changesToken ?: return false
      if (prefs.sharedPending) return false
      if (prefs.pendingPurges.isNotEmpty() || vault.wrappedToUpload() != null) return false
      if (folderDao.getAll().any { it.dirty } || noteDao.getAll().any { it.dirty }) return false
      if (attachmentDao.getAll().any { it.remoteId == null || it.deletedAt != null }) return false
      val (changes, next) =
        try {
          store.changes(token)
        } catch (error: DriveException) {
          prefs.changesToken = null
          return false
        }
      val quiet = changes.all { isOwnWrite(it) }
      if (quiet) prefs.changesToken = next
      return quiet
    }

    private suspend fun isOwnWrite(change: DriveChange): Boolean {
      val file = change.file ?: return false
      if (change.removed || file.trashed) return false
      val props = file.appProperties.orEmpty()
      // not a file of IndexNotes (a folder, for instance): it changes nothing here
      if (props[DriveApi.PROP_APP] != DriveApi.APP_MARK) return true
      val kind = props[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: return false
      val id = props[DriveApi.PROP_ID] ?: return false
      val state = syncStates.get(nameOf(kind), id, PROVIDER_DRIVE) ?: return false
      return state.remoteId == file.id && file.sha256Checksum?.equals(state.contentHash, ignoreCase = true) == true
    }

    /**
     * The files joined to notes: each one its own Drive file, sent once (an attachment does not
     * change), received when missing here, deleted only when removed by hand on a device. Those
     * of a locked note go encrypted with the vault key, name and type included; one sent before
     * its note was locked is replaced. Shared folders keep theirs here.
     */
    private suspend fun syncAttachments(
      store: SyncStore,
      root: String,
      files: List<RemoteFile>,
      shared: Set<String>,
      now: Long,
    ) {
      val notes = noteDao.getAll().associateBy { it.id }
      val stored = files.filter { it.properties[DriveApi.PROP_KIND] == KIND_ATTACHMENT }.associateBy { it.id }
      val tombstones = tombstonesOf(files).filter { it.key.startsWith(ATTACHMENT_KEY) }
      val local = attachmentDao.getAll().filterNot { shareKey(SyncKind.NOTE, it.noteId) in shared }.associateBy { it.id }
      // joined again from a backup since it was removed: it stays, and is sent
      val (outdated, valid) =
        tombstones.partition { tombstone ->
          local[tombstone.key.removePrefix(ATTACHMENT_KEY)]?.let {
            it.remoteId == null && it.deletedAt == null &&
              it.createdAt > tombstone.purgedAt
          } ==
            true
        }
      outdated.forEach { store.delete(it.fileId) }
      val buried = valid.map { it.key.removePrefix(ATTACHMENT_KEY) }.toSet()
      val plan =
        planAttachments(
          local = local.values.map { LocalAttachment(it.id, it.noteId, it.remoteId, it.deletedAt != null) },
          remote =
            stored.values
              .filterNot { shareKey(SyncKind.NOTE, it.properties[PROP_NOTE].orEmpty()) in shared }
              .mapNotNull { file ->
                file.properties[DriveApi.PROP_ID]?.let { RemoteAttachment(it, file.id, file.properties[PROP_SEALED] == "1") }
              },
          buried = buried,
          mustSeal =
            if (vault.hasKey()) {
              notes.values
                .filter { it.locked }
                .map { it.id }
                .toSet()
            } else {
              emptySet()
            },
        )
      for (id in plan.bury) {
        if (tombstones.none { it.key == ATTACHMENT_KEY + id }) bury(store, root, ATTACHMENT_KEY + id, Burial(now, null))
        attachmentDao.delete(id)
      }
      plan.forget.forEach { attachmentStore.forget(it) }
      plan.eraseFiles.forEach { store.delete(it) }
      plan.adopt.forEach { (id, fileId) -> attachmentDao.upsert(local.getValue(id).copy(remoteId = fileId)) }
      for ((id, replaced) in plan.send) {
        val sent =
          try {
            sendAttachment(store, root, local.getValue(id))
          } catch (error: DriveException) {
            // this file is refused, the others go on
            if (error.code !in REFUSED) throw error
            log.log("Pièce jointe refusée par Google Drive (${error.code}), les autres continuent")
            false
          }
        if (sent) replaced.forEach { store.delete(it) }
      }
      for (attachment in plan.receive) {
        receiveAttachment(store, stored.getValue(attachment.fileId), attachment.id)
      }
      tombstones
        .filter { now - it.purgedAt > TOMBSTONE_MS && it.key.removePrefix(ATTACHMENT_KEY) !in local }
        .forEach { store.delete(it.fileId) }
    }

    private suspend fun sendAttachment(
      store: SyncStore,
      root: String,
      attachment: AttachmentEntity,
    ): Boolean {
      val note = noteDao.get(attachment.noteId) ?: return false
      val file = attachmentStore.file(attachment.id)
      if (file.exists().not()) return false
      if (note.locked && vault.hasKey().not()) {
        waitingLocked++
        return false
      }
      val properties =
        mutableMapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to KIND_ATTACHMENT,
          DriveApi.PROP_ID to attachment.id,
          PROP_NOTE to attachment.noteId,
        )
      val name = "attachment-${attachment.id}"
      val remoteId =
        if (note.locked) {
          properties[PROP_SEALED] = "1"
          // kept until it is sent: each encryption differs, an interrupted upload needs the same bytes
          val sealed = attachmentStore.sealedCopy(attachment.id)
          if (sealed.exists().not()) {
            val inner = attachment.name + "\n" + attachment.mime + "\n" + Base64.getEncoder().encodeToString(file.readBytes())
            val part = File(sealed.path + ".part")
            part.writeText(vault.encrypt(attachment.id, inner))
            if (part.renameTo(sealed).not()) throw IOException("Storage")
          }
          store
            .createFile(root, name, properties, sealed, "application/octet-stream", "sealed-" + attachment.id)
            .also { sealed.delete() }
        } else {
          properties[PROP_NAME] = shortName(attachment.name, MAX_PROPERTY)
          properties[PROP_MIME] = shortName(attachment.mime, MAX_PROPERTY)
          store.createFile(root, name, properties, file, attachment.mime, attachment.id)
        }
      attachmentDao.upsert(attachment.copy(remoteId = remoteId))
      return true
    }

    private suspend fun receiveAttachment(
      store: SyncStore,
      file: RemoteFile,
      id: String,
    ) {
      val noteId = file.properties[PROP_NOTE] ?: return
      // the note comes first; its files at the next sync
      if (noteDao.get(noteId) == null) return
      val joined = store.readJoined(file)
      val raw = joined.content
      if (file.properties[PROP_SEALED] == "1") {
        val inner =
          vault.decrypt(id, String(raw)) ?: run {
            waitingLocked++
            return
          }
        val (name, mime, data) = inner.split('\n', limit = 3).takeIf { it.size == 3 } ?: return
        attachmentStore.receive(id, noteId, name, mime, Base64.getDecoder().decode(data), file.id)
      } else {
        val name = joined.properties[PROP_NAME] ?: "fichier"
        val mime = joined.properties[PROP_MIME] ?: "application/octet-stream"
        attachmentStore.receive(id, noteId, name, mime, raw, file.id)
      }
    }

    /** The text of a note received from Drive, decrypted if needed; null without the key. */
    private fun readable(payload: NotePayload): NotePayload? {
      if (payload.encrypted.not()) return payload
      val text = vault.decrypt(payload.id, payload.body)
      if (text == null) {
        waitingLocked++
        return null
      }
      return payload.copy(body = text, encrypted = false)
    }

    /**
     * The vault key file of Drive, found by the other devices. Missing (first sync, folder
     * erased, another account), the phone that has the key puts it back: without it the locked
     * notes would be unreadable elsewhere.
     */
    private suspend fun syncVault(
      store: SyncStore,
      root: String,
      files: List<RemoteFile>,
    ) {
      // two phones set up at the same moment left two keys: every phone picks the same one
      val remote = files.filter { it.properties[DriveApi.PROP_KIND] == KIND_VAULT }.minByOrNull { it.id }
      if (remote != null) {
        vault.foundOnDrive(store.read(remote.id), unreadable = vault.waiting.value > 0)
        return
      }
      val wrapped = vault.wrapped() ?: return
      val properties =
        mapOf(DriveApi.PROP_APP to DriveApi.APP_MARK, DriveApi.PROP_KIND to KIND_VAULT, DriveApi.PROP_ID to KIND_VAULT)
      store.create(root, "IndexNotes - cle de chiffrement.json", properties, "{\"wrapped\":\"$wrapped\"}")
      vault.markUploaded()
    }

    private suspend fun markClean(
      kind: SyncKind,
      id: String,
      updatedAt: Long,
    ) {
      when (kind) {
        SyncKind.FOLDER -> folderDao.markClean(id, updatedAt)
        SyncKind.NOTE -> noteDao.markClean(id, updatedAt)
      }
    }

    /** What this sync left for an item: its file, the SHA-256 of its content, its text at this moment. */
    private suspend fun remember(
      kind: SyncKind,
      id: String,
      remoteId: String?,
      content: String,
      body: String?,
    ) {
      syncStates.upsert(SyncStateEntity(nameOf(kind), id, PROVIDER_DRIVE, remoteId, sha256Hex(content), body, System.currentTimeMillis()))
    }

    private fun nameOf(kind: SyncKind) = if (kind == SyncKind.FOLDER) "folder" else "note"

    private fun kindOf(name: String) =
      when (name) {
        "folder" -> SyncKind.FOLDER
        "note" -> SyncKind.NOTE
        else -> null
      }

    private companion object {
      const val KIND_VAULT = "vault"
      const val KIND_ATTACHMENT = "attachment"
      const val KIND_PURGED = "purged"
      const val NOTE_KEY = "note:"
      const val FOLDER_KEY = "folder:"
      const val ATTACHMENT_KEY = "attachment:"
      const val TOMBSTONE_MS = TOMBSTONE_DAYS * 24L * 60 * 60 * 1000
      const val PROP_NOTE = "noteId"
      const val PROP_VERSION = "version"
      const val PROP_FORKED = "forked"
      const val PROP_NAME = "name"
      const val PROP_MIME = "mime"
      const val PROP_SEALED = "sealed"

      // Drive allows 124 bytes for a property, its name included
      const val MAX_PROPERTY = 116
      const val PROVIDER_DRIVE = "gdrive"
      const val HTTP_UNAUTHORIZED = 401

      // the request itself is refused: trying it again gives the same answer
      val REFUSED = setOf(400, 413, 415)
    }
  }
