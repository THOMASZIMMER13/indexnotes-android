package fr.tzimmer.indexnotes.data.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.domain.LocalRecord
import fr.tzimmer.indexnotes.domain.RemoteRecord
import fr.tzimmer.indexnotes.domain.SyncAction
import fr.tzimmer.indexnotes.domain.SyncKind
import fr.tzimmer.indexnotes.domain.planSync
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
    moshi: Moshi,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val folderAdapter = moshi.adapter(FolderPayload::class.java)
    private val noteAdapter = moshi.adapter(NotePayload::class.java)
    private var started = false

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

    /** « Synchroniser maintenant ». */
    fun syncNow() {
      scope.launch { sync() }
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

    private suspend fun enableAndSync() {
      prefs.enabled = true
      sync()
    }

    private suspend fun sync() {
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
          val summary = runSync(token)
          val now = System.currentTimeMillis()
          prefs.lastSyncAt = now
          _state.value = SyncState.Synced(now)
          log.log(
            "Synchronisation terminée : ${summary.uploaded} envoyés, ${summary.downloaded} reçus, ${summary.deleted} effacés de Drive",
          )
        } catch (error: DriveException) {
          // le dossier « IndexNotes » a été supprimé de Drive : il sera recréé la prochaine fois
          if (error.code == HTTP_NOT_FOUND) prefs.rootFolderId = null
          log.log("Synchronisation : erreur Google Drive ${error.code} (${error.message})")
          _state.value = SyncState.Error(error.message ?: "Google Drive", prefs.lastSyncAt)
        } catch (error: IOException) {
          log.log("Synchronisation interrompue : réseau (${error.javaClass.simpleName})")
          _state.value = SyncState.Offline(prefs.lastSyncAt)
        }
      }
    }

    /** Ce qu'une synchronisation a transféré, pour le journal. */
    private data class SyncSummary(
      val uploaded: Int,
      val downloaded: Int,
      val deleted: Int,
    )

    private suspend fun runSync(token: String): SyncSummary {
      val root = prefs.rootFolderId ?: api.findOrCreateRootFolder(token).also { prefs.rootFolderId = it }

      val remote =
        api.listFiles(token, root).mapNotNull { file ->
          val props = file.appProperties ?: return@mapNotNull null
          val kind = props[DriveApi.PROP_KIND]?.let { kindOf(it) } ?: return@mapNotNull null
          val id = props[DriveApi.PROP_ID] ?: return@mapNotNull null
          val updatedAt = props[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L
          RemoteRecord(id, kind, file.id, updatedAt)
        }

      // effacés pour de bon sur le téléphone : leur fichier part de Drive, sinon ils reviendraient
      val pending = prefs.pendingRemoteDeletes
      val (purged, kept) = remote.partition { "${nameOf(it.kind)}:${it.id}" in pending }
      purged.forEach { api.delete(token, it.fileId) }
      prefs.pendingRemoteDeletes = prefs.pendingRemoteDeletes - pending

      val folders = folderDao.getAll().associateBy { it.id }
      val notes = noteDao.getAll().associateBy { it.id }
      val local =
        folders.values.map { LocalRecord(it.id, SyncKind.FOLDER, it.updatedAt, it.dirty) } +
          notes.values.map {
            LocalRecord(it.id, SyncKind.NOTE, it.updatedAt, it.dirty, empty = it.title.isBlank() && it.body.isBlank())
          }

      val plan = planSync(local, kept)
      for (action in plan) {
        when (action) {
          is SyncAction.Upload -> upload(token, root, action, folders, notes)
          is SyncAction.Download -> download(token, action)
          is SyncAction.MarkClean -> markClean(action.kind, action.id, action.updatedAt)
        }
      }
      return SyncSummary(
        uploaded = plan.count { it is SyncAction.Upload },
        downloaded = plan.count { it is SyncAction.Download },
        deleted = purged.size,
      )
    }

    private suspend fun upload(
      token: String,
      root: String,
      action: SyncAction.Upload,
      folders: Map<String, fr.tzimmer.indexnotes.data.local.FolderEntity>,
      notes: Map<String, fr.tzimmer.indexnotes.data.local.NoteEntity>,
    ) {
      val (json, updatedAt) =
        when (action.kind) {
          SyncKind.FOLDER -> folders.getValue(action.id).let { folderAdapter.toJson(it.toPayload()) to it.updatedAt }
          SyncKind.NOTE -> notes.getValue(action.id).let { noteAdapter.toJson(it.toPayload()) to it.updatedAt }
        }
      val properties =
        mapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to nameOf(action.kind),
          DriveApi.PROP_ID to action.id,
          DriveApi.PROP_UPDATED to updatedAt.toString(),
        )
      when (val fileId = action.fileId) {
        null -> api.create(token, root, "${nameOf(action.kind)}-${action.id}.json", properties, json)
        else -> api.update(token, fileId, properties, json)
      }
      markClean(action.kind, action.id, updatedAt)
    }

    private suspend fun download(
      token: String,
      action: SyncAction.Download,
    ) {
      val json = api.download(token, action.fileId)
      when (action.kind) {
        SyncKind.FOLDER -> {
          folderAdapter.fromJson(json)?.let { folderDao.upsert(it.toEntity()) }
        }

        SyncKind.NOTE -> {
          noteAdapter.fromJson(json)?.let { payload ->
            // une note dont le dossier n'est pas (encore) là reste visible, sans dossier
            val folderId = payload.folderId?.takeIf { folderDao.get(it) != null }
            noteDao.upsert(payload.toEntity().copy(folderId = folderId))
          }
        }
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
      const val HTTP_NOT_FOUND = 404
    }
  }
