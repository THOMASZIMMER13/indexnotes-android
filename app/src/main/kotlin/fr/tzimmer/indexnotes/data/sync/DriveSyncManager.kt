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
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.LocalRecord
import fr.tzimmer.indexnotes.domain.MergeFile
import fr.tzimmer.indexnotes.domain.RemoteRecord
import fr.tzimmer.indexnotes.domain.SyncAction
import fr.tzimmer.indexnotes.domain.SyncKind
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
      onDone: (fileId: String?, error: String?) -> Unit,
    ) = shareAction(onDone) { token ->
      val root = resolveRoot(token)
      val share = sharedFolders.create(token, root, folderId)
      api.share(token, share.fileId, email.trim())
      share.fileId
    }

    /** Opens the shared file the Google picker just granted; [onDone] receives the folder name. */
    fun joinShare(
      fileId: String,
      onDone: (name: String?, error: String?) -> Unit,
    ) = shareAction(onDone) { token -> sharedFolders.join(token, fileId) }

    /** The owner stops sharing, a guest leaves. */
    fun endShare(
      share: Share,
      onDone: (String?, String?) -> Unit,
    ) = shareAction(onDone) { token ->
      if (share.owner) sharedFolders.stop(token, share) else sharedFolders.leave(share)
      share.folderId
    }

    /** The people a shared folder is shared with (its owner left out). */
    fun listAccess(
      share: Share,
      onDone: (List<DrivePermission>?, String?) -> Unit,
    ) = shareAction(onDone, syncAfter = false) { token ->
      api.permissions(token, share.fileId).filter { it.role != "owner" }
    }

    /** Withdraws one person's access to a shared folder. */
    fun removeAccess(
      share: Share,
      permissionId: String,
      onDone: (Unit?, String?) -> Unit,
    ) = shareAction(onDone, syncAfter = false) { token -> api.removePermission(token, share.fileId, permissionId) }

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

    /** The "IndexNotes" Drive folder: the oldest one, the others merged into it (point S6). */
    private suspend fun resolveRoot(token: String): String {
      val folders = api.rootFolders(token)
      val kept = folders.firstOrNull()?.id ?: api.findOrCreateRootFolder(token)
      for (duplicate in folders.drop(1)) mergeRoot(token, duplicate.id, kept)
      prefs.rootFolderId = kept
      return kept
    }

    private suspend fun mergeRoot(
      token: String,
      duplicateId: String,
      keptId: String,
    ) {
      fun filesOf(list: List<DriveFile>) =
        list.map { file ->
          val props = file.appProperties.orEmpty()
          val key = props[DriveApi.PROP_KIND]?.let { kind -> props[DriveApi.PROP_ID]?.let { "$kind:$it" } }
          MergeFile(file.id, key, props[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L)
        }
      val plan = planRootMerge(filesOf(api.listFiles(token, keptId)), filesOf(api.listFiles(token, duplicateId)))
      plan.move.forEach { api.move(token, it, from = duplicateId, to = keptId) }
      plan.delete.forEach { api.delete(token, it) }
      api.delete(token, duplicateId)
      log.log("Google Drive : deux dossiers « IndexNotes » réunis en un (${plan.move.size} fichiers déplacés)")
    }

    private fun <T> shareAction(
      onDone: (T?, String?) -> Unit,
      syncAfter: Boolean = true,
      block: suspend (String) -> T,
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
              result = block(outcome.value)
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
      runSyncLocked()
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

    private suspend fun runSyncLocked() {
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
              runSync(token)
            } catch (error: DriveException) {
              // jeton refusé (expiré, ou accès retiré puis rendu) : un jeton neuf, une seule fois
              if (error.code != HTTP_UNAUTHORIZED) throw error
              auth.clearToken(token)
              when (val outcome = auth.authorize()) {
                is AuthOutcome.Token -> {
                  runSync(outcome.value)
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

    private suspend fun runSync(token: String): SyncSummary {
      val root = resolveRoot(token)

      val files = api.listFiles(token, root)
      waitingLocked = 0
      syncVault(token, root, files)
      // shared folders first: their items are then left out of the personal sync
      val shared = sharedFolders.syncAll(token, files)
      val remote =
        files.mapNotNull { file ->
          val props = file.appProperties ?: return@mapNotNull null
          val kind = props[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: return@mapNotNull null
          val id = props[DriveApi.PROP_ID] ?: return@mapNotNull null
          val updatedAt = props[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L
          RemoteRecord(id, kind, file.id, updatedAt)
        }

      // effacés pour de bon sur le téléphone : leur fichier part de Drive, sinon ils reviendraient
      val pending = prefs.pendingRemoteDeletes
      val (purged, kept) = remote.partition { "${nameOf(it.kind)}:${it.id}" in pending || "${nameOf(it.kind)}:${it.id}" in shared }
      purged.forEach { api.delete(token, it.fileId) }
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
      for (action in plan) {
        when (action) {
          is SyncAction.Upload -> {
            upload(token, root, action, folders, notes)
          }

          is SyncAction.Download -> {
            download(token, action.kind, action.fileId)
          }

          is SyncAction.MarkClean -> {
            markClean(action.kind, action.id, action.updatedAt)
          }

          is SyncAction.Conflict -> {
            // la version du téléphone est gardée en copie « (conflit) », puis celle de Drive arrive
            notes[action.id]?.let { repository.keepConflictCopy(it) }
            download(token, action.kind, action.fileId)
            log.log("Conflit : une note modifiée sur deux appareils, les deux versions sont gardées")
          }
        }
      }
      vault.setWaiting(waitingLocked)
      val conflicts = plan.count { it is SyncAction.Conflict }
      if (conflicts > 0) announcer.announce(context.resources.getQuantityString(R.plurals.sync_conflicts, conflicts, conflicts))
      return SyncSummary(
        uploaded = plan.count { it is SyncAction.Upload },
        downloaded = plan.count { it is SyncAction.Download },
        deleted = purged.size,
        conflicts = conflicts,
      )
    }

    private suspend fun upload(
      token: String,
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

          note.locked -> {
            val sealed = note.toPayload().let { it.copy(body = vault.encrypt(it.id, it.body), encrypted = true) }
            noteAdapter.toJson(sealed) to note.updatedAt
          }

          else -> {
            noteAdapter.toJson(note.toPayload()) to note.updatedAt
          }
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
      when {
        fileId == null -> {
          api.create(token, root, name, properties, json)
        }

        // a locked note goes to a new file: Drive keeps no earlier, readable version of it
        note?.locked == true -> {
          api.create(token, root, name, properties, json)
          api.delete(token, fileId)
        }

        else -> {
          api.update(token, fileId, properties, json)
        }
      }
      markClean(action.kind, action.id, updatedAt)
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
      token: String,
      root: String,
      files: List<DriveFile>,
    ) {
      val remote = files.firstOrNull { it.appProperties?.get(DriveApi.PROP_KIND) == KIND_VAULT }
      if (remote != null) {
        vault.foundOnDrive(api.download(token, remote.id))
        return
      }
      val wrapped = vault.wrappedToUpload() ?: return
      val properties =
        mapOf(DriveApi.PROP_APP to DriveApi.APP_MARK, DriveApi.PROP_KIND to KIND_VAULT, DriveApi.PROP_ID to KIND_VAULT)
      api.create(token, root, "IndexNotes - cle de chiffrement.json", properties, "{\"wrapped\":\"$wrapped\"}")
      vault.markUploaded()
    }

    private suspend fun download(
      token: String,
      kind: SyncKind,
      fileId: String,
    ) {
      val json = api.download(token, fileId)
      try {
        when (kind) {
          SyncKind.FOLDER -> {
            folderAdapter.fromJson(json)?.let { folderDao.upsert(it.toEntity()) }
          }

          SyncKind.NOTE -> {
            noteAdapter.fromJson(json)?.let { readable(it) }?.let { payload ->
              // une note dont le dossier n'est pas (encore) là reste visible, sans dossier
              val folderId = payload.folderId?.takeIf { folderDao.get(it) != null }
              noteDao.upsert(payload.toEntity().copy(folderId = folderId))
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
      const val HTTP_NOT_FOUND = 404
      const val HTTP_UNAUTHORIZED = 401
    }
  }
