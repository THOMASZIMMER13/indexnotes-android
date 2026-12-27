package fr.tzimmer.indexnotes.data.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException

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
 * La synchronisation, avec Google Drive ou un serveur WebDAV. Le téléphone reste la source de vérité : on n'attend
 * jamais le réseau pour écrire. Elle se lance à l'ouverture de l'app, [CHANGE_DEBOUNCE_MS]
 * après une modification (anti-rebond), au retour du réseau et à la demande. Une seule à la fois.
 */
@Singleton
class DriveSyncManager
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val auth: GoogleAccess,
    private val api: DriveApi,
    private val client: OkHttpClient,
    private val webDav: WebDavSettings,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    private val attachmentDao: AttachmentDao,
    private val prefs: SyncPreferences,
    private val log: AppLog,
    private val announcer: Announcer,
    private val sharedFolders: SharedFolders,
    private val engine: SyncEngine,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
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
        // a note, or a file joined to one: an attachment alone does not change its note
        combine(noteDao.observeDirtyCount(), attachmentDao.observePendingCount()) { notes, files -> notes + files }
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

    /** Google Drive can be offered in this version of the app. */
    val googleAvailable: Boolean get() = auth.available

    private val _provider = MutableStateFlow(prefs.provider)

    /** Where the notes are synced. */
    val provider: StateFlow<SyncProvider> = _provider.asStateFlow()

    /** "Google Drive" or "Serveur WebDAV", said before each state. */
    fun serviceName(): String =
      context.getString(if (prefs.provider == SyncProvider.WEBDAV) R.string.service_webdav else R.string.service_drive)

    private fun setProvider(value: SyncProvider) {
      prefs.provider = value
      _provider.value = value
    }

    /** Signs in to a WebDAV server, tried first; [onDone] receives what went wrong, or null. */
    fun connectWebDav(
      address: String,
      user: String,
      password: String,
      onDone: (String?) -> Unit,
    ) {
      scope.launch {
        val url = WebDavSettings.cleanAddress(address)
        val account = url?.let { WebDavAccount(it, user.trim(), password) }
        val failure =
          if (account == null) {
            context.getString(R.string.webdav_bad_address)
          } else {
            try {
              mutex.withLock { WebDavStore(client, account).check() }
              null
            } catch (error: CancellationException) {
              throw error
            } catch (error: DriveException) {
              when (error.code) {
                HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> context.getString(R.string.webdav_refused)
                HTTP_NOT_FOUND, HTTP_NOT_ALLOWED, HTTP_CONFLICT -> context.getString(R.string.webdav_no_folder)
                else -> context.getString(R.string.webdav_failed, error.message.orEmpty())
              }
            } catch (error: SSLException) {
              context.getString(R.string.webdav_certificate)
            } catch (error: IOException) {
              context.getString(R.string.webdav_failed, error.message ?: error.javaClass.simpleName)
            }
          }
        withContext(Dispatchers.Main) { onDone(failure) }
        if (failure == null) {
          webDav.account = account
          setProvider(SyncProvider.WEBDAV)
          enableAndSync()
        }
      }
    }

    /** « Se connecter à Google Drive » : directement si l'accès est déjà accordé, sinon consentement. */
    fun connect() {
      scope.launch {
        setProvider(SyncProvider.GOOGLE_DRIVE)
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
      webDav.account = null
      prefs.rootFolderId = null
      // these belong to the account; the rest is compared again if another one is connected
      prefs.changesToken = null
      prefs.accountEmail = null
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
        is SyncState.NeedsConsent -> prefs.backgroundError = context.getString(R.string.sync_needs_consent, serviceName())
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
          val outcome = if (prefs.provider == SyncProvider.GOOGLE_DRIVE) auth.authorize() else null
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
      prefs.accountEmail = null
      prefs.accountToCheck = true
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
            context.getString(R.string.sync_error, serviceName(), current.message).takeIf { manual || previous !is SyncState.Error }
          }

          is SyncState.NeedsConsent -> {
            context.getString(R.string.sync_needs_consent, serviceName()).takeIf { manual || previous !is SyncState.NeedsConsent }
          }

          is SyncState.Offline -> {
            context.getString(R.string.sync_offline, serviceName()).takeIf { manual }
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

        try {
          val summary =
            when (prefs.provider) {
              SyncProvider.GOOGLE_DRIVE -> runOnDrive(full) ?: return
              SyncProvider.WEBDAV -> runOnWebDav(full) ?: return
            }
          val now = System.currentTimeMillis()
          prefs.lastSyncAt = now
          _state.value = SyncState.Synced(now)
          log.log(
            "Synchronisation terminée : ${summary.uploaded} envoyés, ${summary.downloaded} reçus, " +
              "${summary.deleted} effacés du serveur, ${summary.conflicts} conflits",
          )
        } catch (error: CancellationException) {
          throw error
        } catch (error: DriveException) {
          // le dossier « IndexNotes » a été supprimé : il sera recréé la prochaine fois
          if (error.code == HTTP_NOT_FOUND) prefs.rootFolderId = null
          log.log("Synchronisation : erreur ${error.message}")
          _state.value = SyncState.Error(error.message ?: serviceName(), prefs.lastSyncAt)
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

    /** One sync with Google Drive; null when it could not start (the state then says why). */
    private suspend fun runOnDrive(full: Boolean): SyncSummary? {
      val token = tokenOrState() ?: return null
      return try {
        engine.run(driveStore(token), full)
      } catch (error: DriveException) {
        // jeton refusé (expiré, ou accès retiré puis rendu) : un jeton neuf, une seule fois
        if (error.code != HTTP_UNAUTHORIZED) throw error
        auth.clearToken(token)
        engine.run(driveStore(tokenOrState() ?: return null), full)
      }
    }

    private suspend fun tokenOrState(): String? =
      when (val outcome = auth.authorize()) {
        is AuthOutcome.Token -> {
          outcome.value
        }

        is AuthOutcome.NeedsConsent -> {
          _state.value = SyncState.NeedsConsent(outcome.intent)
          null
        }

        is AuthOutcome.Failed -> {
          log.log("Synchronisation : autorisation Google refusée (${outcome.message})")
          _state.value = SyncState.Error(outcome.message, prefs.lastSyncAt)
          null
        }
      }

    /** One sync with the WebDAV server, started over when another device wrote at the same moment. */
    private suspend fun runOnWebDav(full: Boolean): SyncSummary? {
      val account = webDav.account
      if (account == null) {
        _state.value = SyncState.Error(context.getString(R.string.webdav_sign_in_again), prefs.lastSyncAt)
        return null
      }
      repeat(BUSY_ATTEMPTS) {
        try {
          return engine.run(WebDavStore(client, account), full)
        } catch (error: StoreChanged) {
          log.log("Synchronisation : un autre appareil écrit en même temps, nouvel essai")
        }
      }
      return engine.run(WebDavStore(client, account), full)
    }

    /**
     * "Vérifier les fichiers Drive": after a sync, each file of Drive is compared with what this
     * phone last sent or received (SHA-256). A file changed outside IndexNotes is sent again
     * from the phone, so that it comes back to what the app wrote.
     */
    fun checkIntegrity() {
      engine.requestCheck()
      syncNow(manual = true)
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

    private fun driveStore(token: String) = DriveStore(api, token, prefs, log)

    private fun connectivity() = context.getSystemService(ConnectivityManager::class.java)

    private fun isOnline(): Boolean {
      val manager = connectivity()
      val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
      return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private companion object {
      const val CHANGE_DEBOUNCE_MS = 5_000L
      const val HTTP_NOT_FOUND = 404
      const val HTTP_UNAUTHORIZED = 401
      const val HTTP_FORBIDDEN = 403
      const val HTTP_NOT_ALLOWED = 405
      const val HTTP_CONFLICT = 409
      const val BUSY_ATTEMPTS = 2
    }
  }
