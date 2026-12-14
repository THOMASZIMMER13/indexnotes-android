package fr.tzimmer.indexnotes.data.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.SyncStateDao
import fr.tzimmer.indexnotes.data.local.SyncStateEntity
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.LocalRecord
import fr.tzimmer.indexnotes.domain.MergeFile
import fr.tzimmer.indexnotes.domain.RemoteRecord
import fr.tzimmer.indexnotes.domain.SyncAction
import fr.tzimmer.indexnotes.domain.SyncKind
import fr.tzimmer.indexnotes.domain.merge3
import fr.tzimmer.indexnotes.domain.planRootMerge
import fr.tzimmer.indexnotes.domain.planSync
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** Où en est la synchronisation avec Google Drive (affiché et lu par TalkBack). */
sealed interface SyncState {
  /** Pas encore connecté à Google Drive : tout reste sur le téléphone. */
  data object NotConnected : SyncState

  /** Google demande de choisir le compte et d'autoriser l'accès. */
  data class NeedsConsent(
    val intent: PendingIntent,
  ) : SyncState

  data object Syncing : SyncState

  data class Synced(
    val at: Long,
  ) : SyncState

  /** Pas de réseau : les modifications attendent sur le téléphone. */
  data class Offline(
    val lastSyncAt: Long?,
  ) : SyncState

  data class Error(
    val message: String,
    val lastSyncAt: Long?,
  ) : SyncState
}

/**
 * La synchronisation avec Google Drive. Le téléphone reste la source de vérité : on n'attend
 * jamais le réseau pour écrire. Elle se lance à l'ouverture de l'app, [CHANGE_DEBOUNCE_MS]
 * après une modification (anti-rebond), au retour du réseau et à la demande. Une seule à la fois.
 */
@Singleton
class DriveSyncManager
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val auth: DriveAuth,
    private val api: DriveApi,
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val folderAdapter = moshi.adapter(FolderPayload::class.java)
    private val noteAdapter = moshi.adapter(NotePayload::class.java)
    private var started = false

    // locked notes not sent or not readable in this sync: no vault key on this phone
    private var waitingLocked = 0

    private val _state =
      MutableStateFlow<SyncState>(if (prefs.enabled) SyncState.Synced(prefs.lastSyncAt ?: 0L) else SyncState.NotConnected)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /** À l'ouverture de l'app : une synchronisation, puis à chaque modification et retour du réseau. */
    @OptIn(FlowPreview::class)
    fun start() {
      if (started) return
      started = true
      if (prefs.enabled) syncNow()

      scope.launch {
        noteDao
          .observeDirtyCount()
          .drop(1)
          .filter { it > 0 }
          .debounce(CHANGE_DEBOUNCE_MS)
          .collect { if (prefs.enabled) sync() }
      }

      connectivity().registerDefaultNetworkCallback(
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            if (prefs.enabled && _state.value is SyncState.Offline) syncNow()
          }
        },
      )
    }

    /** Une synchronisation ; [manual] : demandée par « Synchroniser maintenant » (son résultat est annoncé). */
    fun syncNow(manual: Boolean = false) {
      scope.launch { sync(manual) }
    }

    /** « Se connecter à Google Drive » : directement si l'accès est déjà accordé, sinon consentement. */
    fun connect() {
      scope.launch {
        when (val outcome = auth.authorize()) {
          is AuthOutcome.Token -> enableAndSync()
          is AuthOutcome.NeedsConsent -> _state.value = SyncState.NeedsConsent(outcome.intent)
          is AuthOutcome.Failed -> _state.value = SyncState.Error(outcome.message, prefs.lastSyncAt)
        }
      }
    }

    /** Le retour de l'écran de consentement de Google. */
    fun onConsentResult(data: Intent?) {
      when (val outcome = auth.fromConsent(data)) {
        is AuthOutcome.Token -> {
          scope.launch { enableAndSync() }
        }

        is AuthOutcome.NeedsConsent -> {
          _state.value = SyncState.NeedsConsent(outcome.intent)
        }

        is AuthOutcome.Failed -> {
          _state.value =
            if (prefs.enabled) SyncState.Error(outcome.message, prefs.lastSyncAt) else SyncState.NotConnected
        }
      }
    }

    /** « Se déconnecter » : les notes restent sur le téléphone et sur Drive, rien n'est effacé. */
    fun disconnect() {
      prefs.enabled = false
      prefs.rootFolderId = null
      _state.value = SyncState.NotConnected
    }

    /** Shares [folderId] with [email]; [onDone] receives the file id, or the error message. */
    fun shareFolder(
      folderId: String,
      email: String,
      readOnly: Boolean,
      onDone: (fileId: String?, error: String?) -> Unit,
    ) = shareAction(onDone) { store ->
      val root = store.root()
      val share = sharedFolders.create(store, root, folderId)
      store.share(share.fileId, email.trim(), readOnly)
      share.fileId
    }

    /** The owner encrypts a shared folder; the other devices receive its key as they sync. */
    fun encryptShare(
      share: Share,
      onDone: (Unit?, String?) -> Unit,
    ) = shareAction(onDone) { store -> sharedFolders.encrypt(store, share) }

    /** Opens the shared file the Google picker just granted; [onDone] receives the folder name. */
    fun joinShare(
      fileId: String,
      onDone: (name: String?, error: String?) -> Unit,
    ) = shareAction(onDone) { store -> sharedFolders.join(store, fileId) }

    /** The owner stops sharing, a guest leaves. */
    fun endShare(
      share: Share,
      onDone: (String?, String?) -> Unit,
    ) = shareAction(onDone) { store ->
      if (share.owner) sharedFolders.stop(store, share) else sharedFolders.leave(share)
      share.folderId
    }

    /** The people a shared folder is shared with (its owner left out). */
    fun listAccess(
      share: Share,
      onDone: (List<DrivePermission>?, String?) -> Unit,
    ) = shareAction(onDone, syncAfter = false) { store ->
      store.permissions(share.fileId).filter { it.role != "owner" }
    }

    /** Withdraws one person's access to a shared folder. */
    fun removeAccess(
      share: Share,
      permissionId: String,
      onDone: (Unit?, String?) -> Unit,
    ) = shareAction(onDone, syncAfter = false) { store ->
      val email = store.permissions(share.fileId).firstOrNull { it.id == permissionId }?.emailAddress
      store.removePermission(share.fileId, permissionId)
      // an encrypted folder gets a new key, which the person who left does not receive
      if (email != null) sharedFolders.rotateKey(store, share, email)
    }

    /**
     * The background sync, under the same lock as the others. False: to try again later (no
     * network). A failure is kept, to be said when the app is next opened.
     */
    suspend fun syncInBackground(): Boolean {
      if (prefs.enabled.not()) return true
      runSyncLocked()
      when (val current = _state.value) {
        is SyncState.Offline -> return false
        is SyncState.Error -> prefs.backgroundError = current.message
        is SyncState.NeedsConsent -> prefs.backgroundError = context.getString(R.string.sync_needs_consent)
        else -> prefs.backgroundError = null
      }
      return true
    }

    private fun <T> shareAction(
      onDone: (T?, String?) -> Unit,
      syncAfter: Boolean = true,
      block: suspend (DriveStore) -> T,
    ) {
      scope.launch {
        var result: T? = null
        var failure: String? = null
        mutex.withLock {
          val outcome = auth.authorize()
          if (prefs.enabled.not() || outcome !is AuthOutcome.Token) {
            failure = context.getString(R.string.share_needs_drive)
          } else {
            try {
              result = block(driveStore(outcome.value))
            } catch (error: CancellationException) {
              throw error
            } catch (error: Exception) {
              log.log("Partage : ${error.javaClass.simpleName}: ${error.message}")
              failure = error.message ?: error.javaClass.simpleName
            }
          }
        }
        withContext(Dispatchers.Main) { onDone(result, failure) }
        if (failure == null && syncAfter) sync()
      }
    }

    private suspend fun enableAndSync() {
      prefs.enabled = true
      sync(manual = true)
    }

    /** Une synchronisation, puis l'annonce de ce qui mérite d'être dit, où que soit l'utilisateur. */
    private suspend fun sync(manual: Boolean = false) {
      val previous = _state.value
      runSyncLocked(full = manual)
      announceOutcome(previous, _state.value, manual)
    }

    /**
     * Une erreur ou une autorisation à renouveler : annoncée quand elle apparaît, pas à chaque
     * nouvel essai automatique. « Synchronisation terminée » : après « Synchroniser maintenant »
     * ou au retour après une erreur. Hors ligne : seulement si l'utilisateur l'a demandée.
     */
    private fun announceOutcome(
      previous: SyncState,
      current: SyncState,
      manual: Boolean,
    ) {
      val text =
        when (current) {
          is SyncState.Error -> {
            context.getString(R.string.sync_error, current.message).takeIf { manual || previous !is SyncState.Error }
          }

          is SyncState.NeedsConsent -> {
            context.getString(R.string.sync_needs_consent).takeIf { manual || previous !is SyncState.NeedsConsent }
          }

          is SyncState.Offline -> {
            context.getString(R.string.sync_offline).takeIf { manual }
          }

          is SyncState.Synced -> {
            context.getString(R.string.sync_done_now).takeIf { manual || previous is SyncState.Error }
          }

          else -> {
            null
          }
        }
      text?.let(announcer::announce)
    }

    private suspend fun runSyncLocked(full: Boolean = false) {
      mutex.withLock {
        if (prefs.enabled.not()) return
        if (isOnline().not()) {
          _state.value = SyncState.Offline(prefs.lastSyncAt)
          return
        }
        _state.value = SyncState.Syncing

        val token =
          when (val outcome = auth.authorize()) {
            is AuthOutcome.Token -> {
              outcome.value
            }

            is AuthOutcome.NeedsConsent -> {
              _state.value = SyncState.NeedsConsent(outcome.intent)
              return
            }

            is AuthOutcome.Failed -> {
              log.log("Synchronisation : autorisation Google refusée (${outcome.message})")
              _state.value = SyncState.Error(outcome.message, prefs.lastSyncAt)
              return
            }
          }

        try {
          val summary =
            try {
              runSync(driveStore(token), full)
            } catch (error: DriveException) {
              // jeton refusé (expiré, ou accès retiré puis rendu) : un jeton neuf, une seule fois
              if (error.code != HTTP_UNAUTHORIZED) throw error
              auth.clearToken(token)
              when (val outcome = auth.authorize()) {
                is AuthOutcome.Token -> {
                  runSync(driveStore(outcome.value), full)
                }

                is AuthOutcome.NeedsConsent -> {
                  _state.value = SyncState.NeedsConsent(outcome.intent)
                  return
                }

                is AuthOutcome.Failed -> {
                  throw error
                }
              }
            }
          val now = System.currentTimeMillis()
          prefs.lastSyncAt = now
          _state.value = SyncState.Synced(now)
          log.log(
            "Synchronisation terminée : ${summary.uploaded} envoyés, ${summary.downloaded} reçus, " +
              "${summary.deleted} effacés de Drive, ${summary.conflicts} conflits",
          )
        } catch (error: CancellationException) {
          throw error
        } catch (error: DriveException) {
          // le dossier « IndexNotes » a été supprimé de Drive : il sera recréé la prochaine fois
          if (error.code == HTTP_NOT_FOUND) prefs.rootFolderId = null
          log.log("Synchronisation : erreur Google Drive ${error.code} (${error.message})")
          _state.value = SyncState.Error(error.message ?: "Google Drive", prefs.lastSyncAt)
        } catch (error: IOException) {
          log.log("Synchronisation interrompue : réseau (${error.javaClass.simpleName})")
          _state.value = SyncState.Offline(prefs.lastSyncAt)
        } catch (error: Exception) {
          // tout le reste : jamais de plantage de l'app, l'erreur est dite et notée
          log.log("Synchronisation : erreur inattendue (${error.javaClass.simpleName}: ${error.message})")
          _state.value = SyncState.Error(error.message ?: error.javaClass.simpleName, prefs.lastSyncAt)
        }
      }
    }

    /** Ce qu'une synchronisation a transféré, pour le journal. */
    private data class SyncSummary(
      val uploaded: Int,
      val downloaded: Int,
      val deleted: Int,
      val conflicts: Int,
    )

    private suspend fun runSync(
      store: DriveStore,
      full: Boolean = true,
    ): SyncSummary {
      // nothing changed here nor on Drive (but this app's own writes): one small request
      if (full.not() && nothingToDo(store)) return SyncSummary(0, 0, 0, 0)
      val startToken =
        try {
          store.startPageToken()
        } catch (error: DriveException) {
          null
        }
      val root = store.root()

      val files = store.list(root)
      waitingLocked = 0
      syncVault(store, root, files)
      // shared folders first: their items are then left out of the personal sync
      val shared = sharedFolders.syncAll(store, files)
      val remote =
        files.mapNotNull { file ->
          val props = file.properties
          val kind = props[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: return@mapNotNull null
          val id = props[DriveApi.PROP_ID] ?: return@mapNotNull null
          val updatedAt = props[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L
          RemoteRecord(id, kind, file.id, updatedAt)
        }

      // effacés pour de bon sur le téléphone : leur fichier part de Drive, sinon ils reviendraient
      val pending = prefs.pendingRemoteDeletes
      val (purged, kept) = remote.partition { "${nameOf(it.kind)}:${it.id}" in pending || "${nameOf(it.kind)}:${it.id}" in shared }
      purged.forEach { store.delete(it.fileId) }
      prefs.pendingRemoteDeletes = prefs.pendingRemoteDeletes - pending

      val folders = folderDao.getAll().associateBy { it.id }
      val notes = noteDao.getAll().associateBy { it.id }
      val everything =
        folders.values.map { LocalRecord(it.id, SyncKind.FOLDER, it.updatedAt, it.dirty, base = it.syncedUpdatedAt) } +
          notes.values.map {
            LocalRecord(
              it.id,
              SyncKind.NOTE,
              it.updatedAt,
              it.dirty,
              empty = it.title.isBlank() && it.body.isBlank(),
              base = it.syncedUpdatedAt,
            )
          }
      val local = everything.filterNot { "${nameOf(it.kind)}:${it.id}" in shared }

      val plan = planSync(local, kept)
      var merged = 0
      for (action in plan) {
        when (action) {
          is SyncAction.Upload -> {
            upload(store, root, action, folders, notes)
          }

          is SyncAction.Download -> {
            download(store, action.kind, action.fileId)
          }

          is SyncAction.MarkClean -> {
            markClean(action.kind, action.id, action.updatedAt)
          }

          is SyncAction.Conflict -> {
            if (mergeBoth(store, root, action, folders, notes)) {
              merged++
              log.log("Note modifiée sur deux appareils : les deux modifications sont fusionnées")
            } else {
              // la version du téléphone est gardée en copie « (conflit) », puis celle de Drive arrive
              notes[action.id]?.let { repository.keepConflictCopy(it) }
              download(store, action.kind, action.fileId)
              log.log("Conflit : une note modifiée sur deux appareils, les deux versions sont gardées")
            }
          }
        }
      }
      vault.setWaiting(waitingLocked)
      val conflicts = plan.count { it is SyncAction.Conflict } - merged
      if (conflicts > 0) announcer.announce(context.resources.getQuantityString(R.plurals.sync_conflicts, conflicts, conflicts))
      if (merged > 0) announcer.announce(context.resources.getQuantityString(R.plurals.sync_merged, merged, merged))
      syncAttachments(store, root, files, shared)
      if (auditRequested) {
        auditRequested = false
        checkFiles(store, root)
      }
      prefs.changesToken = startToken
      return SyncSummary(
        uploaded = plan.count { it is SyncAction.Upload },
        downloaded = plan.count { it is SyncAction.Download },
        deleted = purged.size,
        conflicts = conflicts,
      )
    }

    private suspend fun upload(
      store: DriveStore,
      root: String,
      action: SyncAction.Upload,
      folders: Map<String, fr.tzimmer.indexnotes.data.local.FolderEntity>,
      notes: Map<String, fr.tzimmer.indexnotes.data.local.NoteEntity>,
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
        )
      val fileId = action.fileId
      val name = "${nameOf(action.kind)}-${action.id}.json"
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

    /**
     * A note changed on this phone and on another device: when the two changes touch different
     * lines (and the title, the folder and the trash are the same), both are kept in the note,
     * which is sent back. False when they cannot be merged: the two versions are kept apart.
     */
    private suspend fun mergeBoth(
      store: DriveStore,
      root: String,
      action: SyncAction.Conflict,
      folders: Map<String, fr.tzimmer.indexnotes.data.local.FolderEntity>,
      notes: Map<String, fr.tzimmer.indexnotes.data.local.NoteEntity>,
    ): Boolean {
      val local = notes[action.id] ?: return false
      if (local.locked || local.deletedAt != null) return false
      val base = syncStates.get(nameOf(SyncKind.NOTE), action.id, PROVIDER_DRIVE)?.baseBody ?: return false
      val json = envelopes.unwrap(store.read(action.fileId)) ?: return false
      val remote =
        try {
          noteAdapter.fromJson(json)
        } catch (error: JsonDataException) {
          null
        } catch (error: JsonEncodingException) {
          null
        } ?: return false
      if (remote.encrypted || remote.locked || remote.deletedAt != null) return false
      if (remote.title != local.title || remote.folderId != local.folderId) return false
      val body = merge3(base, local.body, remote.body) ?: return false
      val mergedNote =
        local.copy(
          body = body,
          updatedAt = maxOf(local.updatedAt, remote.updatedAt) + 1,
          dirty = true,
          syncedUpdatedAt = remote.updatedAt,
        )
      noteDao.upsert(mergedNote)
      upload(store, root, SyncAction.Upload(action.id, SyncKind.NOTE, action.fileId), folders, notes + (action.id to mergedNote))
      return true
    }

    @Volatile private var auditRequested = false

    /**
     * "Vérifier les fichiers Drive": after a sync, each file of Drive is compared with what this
     * phone last sent or received (SHA-256). A file changed outside IndexNotes is sent again
     * from the phone, so that it comes back to what the app wrote.
     */
    fun checkIntegrity() {
      auditRequested = true
      syncNow(manual = true)
    }

    private suspend fun checkFiles(
      store: DriveStore,
      root: String,
    ) {
      var checked = 0
      val changed = mutableListOf<Pair<SyncKind, String>>()
      for (file in store.list(root)) {
        val kind = file.properties[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: continue
        val id = file.properties[DriveApi.PROP_ID] ?: continue
        val remoteHash = file.sha256 ?: continue
        val state = syncStates.get(nameOf(kind), id, PROVIDER_DRIVE) ?: continue
        if (state.remoteId != file.id) continue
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
      if (changed.isNotEmpty()) runSync(store)
    }

    /**
     * True when nothing waits to be sent and Drive's list of changes holds only what this phone
     * wrote itself (same file, same SHA-256): the whole folder need not be read again.
     */
    private suspend fun nothingToDo(store: DriveStore): Boolean {
      val token = prefs.changesToken ?: return false
      if (prefs.pendingRemoteDeletes.isNotEmpty() || vault.wrappedToUpload() != null) return false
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
     * "Nouveau format Drive": every item is sent again in format 2, so that the titles of
     * locked notes leave Drive. Turned off, new writes go back to format 1.
     */
    fun setFormat2(enabled: Boolean) {
      prefs.writeFormat2 = enabled
      if (enabled.not()) return
      scope.launch {
        folderDao.markAllDirty()
        noteDao.markAllDirty()
        sync(manual = true)
      }
    }

    /**
     * The files joined to notes: each one its own Drive file, sent once (an attachment does not
     * change), received when missing here, removed on both sides. Those of a locked note go
     * encrypted with the vault key, name and type included. Shared folders keep theirs here.
     */
    private suspend fun syncAttachments(
      store: DriveStore,
      root: String,
      files: List<RemoteFile>,
      shared: Set<String>,
    ) {
      val remote = files.filter { it.properties[DriveApi.PROP_KIND] == KIND_ATTACHMENT }
      val remoteIds = remote.mapNotNull { it.properties[DriveApi.PROP_ID] }.toSet()
      val local = attachmentDao.getAll()
      for (attachment in local) {
        if ("${nameOf(SyncKind.NOTE)}:${attachment.noteId}" in shared) continue
        when {
          attachment.deletedAt != null -> {
            attachment.remoteId?.let { store.delete(it) }
            attachmentDao.delete(attachment.id)
          }

          attachment.remoteId == null -> {
            sendAttachment(store, root, attachment)
          }

          attachment.id !in remoteIds -> {
            // removed on another device
            attachmentStore.forget(attachment.id)
          }
        }
      }
      val known = local.map { it.id }.toSet()
      for (file in remote) {
        val id = file.properties[DriveApi.PROP_ID] ?: continue
        if (id in known) continue
        receiveAttachment(store, file, id)
      }
    }

    private suspend fun sendAttachment(
      store: DriveStore,
      root: String,
      attachment: fr.tzimmer.indexnotes.data.local.AttachmentEntity,
    ) {
      val note = noteDao.get(attachment.noteId) ?: return
      val file = attachmentStore.file(attachment.id)
      if (file.exists().not()) return
      if (note.locked && vault.hasKey().not()) {
        waitingLocked++
        return
      }
      val bytes = file.readBytes()
      val properties =
        mutableMapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to KIND_ATTACHMENT,
          DriveApi.PROP_ID to attachment.id,
          PROP_NOTE to attachment.noteId,
        )
      val remoteId =
        if (note.locked) {
          properties[PROP_SEALED] = "1"
          val inner = attachment.name + "\n" + attachment.mime + "\n" + Base64.getEncoder().encodeToString(bytes)
          store.createBytes(
            root,
            "attachment-${attachment.id}",
            properties,
            vault.encrypt(attachment.id, inner).toByteArray(),
            "application/octet-stream",
          )
        } else {
          properties[PROP_NAME] = attachment.name.take(MAX_PROPERTY)
          properties[PROP_MIME] = attachment.mime.take(MAX_PROPERTY)
          store.createBytes(root, "attachment-${attachment.id}", properties, bytes, attachment.mime)
        }
      attachmentDao.upsert(attachment.copy(remoteId = remoteId))
    }

    private suspend fun receiveAttachment(
      store: DriveStore,
      file: RemoteFile,
      id: String,
    ) {
      val noteId = file.properties[PROP_NOTE] ?: return
      // the note comes first; its files at the next sync
      if (noteDao.get(noteId) == null) return
      val raw = store.readBytes(file.id)
      if (file.properties[PROP_SEALED] == "1") {
        val inner =
          vault.decrypt(id, String(raw)) ?: run {
            waitingLocked++
            return
          }
        val (name, mime, data) = inner.split('\n', limit = 3).takeIf { it.size == 3 } ?: return
        attachmentStore.receive(id, noteId, name, mime, Base64.getDecoder().decode(data), file.id)
      } else {
        val name = file.properties[PROP_NAME] ?: "fichier"
        val mime = file.properties[PROP_MIME] ?: "application/octet-stream"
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

    /** The vault key file of Drive: sent from the phone that made it, found by the others. */
    private suspend fun syncVault(
      store: DriveStore,
      root: String,
      files: List<RemoteFile>,
    ) {
      val remote = files.firstOrNull { it.properties[DriveApi.PROP_KIND] == KIND_VAULT }
      if (remote != null) {
        vault.foundOnDrive(store.read(remote.id))
        return
      }
      val wrapped = vault.wrappedToUpload() ?: return
      val properties =
        mapOf(DriveApi.PROP_APP to DriveApi.APP_MARK, DriveApi.PROP_KIND to KIND_VAULT, DriveApi.PROP_ID to KIND_VAULT)
      store.create(root, "IndexNotes - cle de chiffrement.json", properties, "{\"wrapped\":\"$wrapped\"}")
      vault.markUploaded()
    }

    private suspend fun download(
      store: DriveStore,
      kind: SyncKind,
      fileId: String,
    ) {
      val raw = store.read(fileId)
      val json =
        envelopes.unwrap(raw) { id, sealed -> vault.decrypt(id, sealed) } ?: run {
          if (envelopes.isSealed(raw)) {
            // sealed with the vault key, which this phone does not have yet
            waitingLocked++
            return
          }
          // a newer format, written by a later version of IndexNotes: left as it is
          log.log("Synchronisation : fichier d'un format plus récent ignoré ($fileId)")
          return
        }
      try {
        when (kind) {
          SyncKind.FOLDER -> {
            folderAdapter.fromJson(json)?.let {
              folderDao.upsert(it.toEntity())
              remember(kind, it.id, fileId, raw, null)
            }
          }

          SyncKind.NOTE -> {
            noteAdapter.fromJson(json)?.let { readable(it) }?.let { payload ->
              // une note dont le dossier n'est pas (encore) là reste visible, sans dossier
              val folderId = payload.folderId?.takeIf { folderDao.get(it) != null }
              noteDao.upsert(payload.toEntity().copy(folderId = folderId))
              remember(kind, payload.id, fileId, raw, payload.body)
            }
          }
        }
      } catch (error: JsonDataException) {
        // un fichier abîmé sur Drive n'arrête pas la synchronisation de tout le reste
        log.log("Synchronisation : fichier Drive illisible ignoré ($fileId)")
      } catch (error: JsonEncodingException) {
        log.log("Synchronisation : fichier Drive illisible ignoré ($fileId)")
      }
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
      remoteId: String,
      content: String,
      body: String?,
    ) {
      syncStates.upsert(SyncStateEntity(nameOf(kind), id, PROVIDER_DRIVE, remoteId, sha256Hex(content), body, System.currentTimeMillis()))
    }

    private fun driveStore(token: String) = DriveStore(api, token, prefs, log)

    private fun connectivity() = context.getSystemService(ConnectivityManager::class.java)

    private fun isOnline(): Boolean {
      val manager = connectivity()
      val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
      return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun nameOf(kind: SyncKind) = if (kind == SyncKind.FOLDER) "folder" else "note"

    private fun kindOf(name: String) =
      when (name) {
        "folder" -> SyncKind.FOLDER
        "note" -> SyncKind.NOTE
        else -> null
      }

    private companion object {
      const val CHANGE_DEBOUNCE_MS = 5_000L
      const val KIND_VAULT = "vault"
      const val KIND_ATTACHMENT = "attachment"
      const val PROP_NOTE = "noteId"
      const val PROP_NAME = "name"
      const val PROP_MIME = "mime"
      const val PROP_SEALED = "sealed"

      // Drive allows 124 bytes for a property, its name included
      const val MAX_PROPERTY = 60
      const val PROVIDER_DRIVE = "gdrive"
      const val HTTP_NOT_FOUND = 404
      const val HTTP_UNAUTHORIZED = 401
    }
  }
