package fr.tzimmer.indexnotes.google

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.BuildConfig
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.data.update.UpdateState
import fr.tzimmer.indexnotes.data.update.release
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The updates of the app from its releases on GitHub. The latest one is asked for once a day at
 * most, when the app opens, unless the user turned it off; nothing about the user is sent. The APK
 * must have the SHA-256 that GitHub announces, the signature of the app installed and a higher
 * number; Android verifies the signature again, and asks the user before installing.
 */
@Singleton
class GitHubUpdates
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
    private val announcer: Announcer,
    private val log: AppLog,
    private val installer: UpdateInstaller,
  ) : AppUpdates {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    @Volatile private var receiving: Call? = null

    internal var installedVersion: String = BuildConfig.VERSION_NAME
    internal var clock: () -> Long = System::currentTimeMillis

    // the development version has another identifier: no release can replace it
    override val available = BuildConfig.DEBUG.not()

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _automatic = MutableStateFlow(prefs.getBoolean(KEY_AUTOMATIC, true))
    override val automatic: StateFlow<Boolean> = _automatic.asStateFlow()

    private val _putOff = MutableStateFlow(prefs.getString(KEY_PUT_OFF, null))
    override val putOff: StateFlow<String?> = _putOff.asStateFlow()

    override fun setAutomatic(enabled: Boolean) {
      prefs.edit { putBoolean(KEY_AUTOMATIC, enabled) }
      _automatic.value = enabled
    }

    override fun putOff(release: AppRelease) {
      prefs.edit { putString(KEY_PUT_OFF, release.version) }
      _putOff.value = release.version
    }

    override fun onOpened() {
      if (available.not() || work?.isActive == true) return
      work =
        scope.launch {
          // after the first screen is read
          delay(QUIET_MS)
          openedNow()
        }
    }

    internal suspend fun openedNow() {
      val before = prefs.getString(KEY_VERSION, null)
      if (before != installedVersion) {
        prefs.edit { putString(KEY_VERSION, installedVersion) }
        folder().deleteRecursively()
        if (before != null) announcer.announce(context.getString(R.string.update_done, installedVersion))
      }
      // the version found earlier today, after the app was closed
      if (_state.value == UpdateState.Idle) known()?.let { _state.value = UpdateState.Available(it) }
      val now = clock()
      val next = prefs.getLong(KEY_NEXT, 0)
      // "next" further than a day away: the clock of the phone was changed
      if (_automatic.value.not() || (now < next && next - now <= DAY_MS)) return
      look(asked = false)
    }

    private fun known(): AppRelease? =
      prefs.getString(KEY_ANSWER, null)?.let { parseRelease(it) }?.takeIf { isNewer(it.version, installedVersion) }

    override fun check() {
      if (busy()) return
      work?.cancel()
      work = scope.launch { look(asked = true) }
    }

    // not while Android asks: its question left without an answer, the user can start again
    private fun busy() = _state.value.let { it is UpdateState.Downloading || it == UpdateState.Checking }

    internal suspend fun look(asked: Boolean) {
      val before = _state.value
      _state.value = UpdateState.Checking
      try {
        val answer = runInterruptible { ask() }
        prefs.edit { putLong(KEY_NEXT, clock() + DAY_MS) }
        val found = answer?.let { parseRelease(it) }
        when {
          found == null -> {
            _state.value = if (asked) UpdateState.Failed(UpdateProblem.NOTHING_PUBLISHED, null) else before
          }

          isNewer(found.version, installedVersion) -> {
            prefs.edit { putString(KEY_ANSWER, answer) }
            _state.value = UpdateState.Available(found)
            // by itself, said once for each version
            if (asked || prefs.getString(KEY_SAID, null) != found.version) {
              prefs.edit { putString(KEY_SAID, found.version) }
              val text = if (asked) R.string.update_available else R.string.update_available_home
              announcer.announce(context.getString(text, found.version))
            }
          }

          else -> {
            prefs.edit { remove(KEY_ANSWER) }
            _state.value = UpdateState.UpToDate
            if (asked) announcer.announce(context.getString(R.string.update_none))
          }
        }
      } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        log.log("Recherche d'une mise à jour : ${error.message ?: error.javaClass.simpleName}")
        // only in the journal when nobody asked: tried again in an hour
        prefs.edit { putLong(KEY_NEXT, clock() + HOUR_MS) }
        _state.value = if (asked) UpdateState.Failed(UpdateProblem.NETWORK, before.release) else before
      } finally {
        // stopped on the way
        if (_state.value == UpdateState.Checking) _state.value = before
      }
    }

    /** What GitHub says of the latest release; null when there is none. */
    private fun ask(): String? {
      val request =
        Request
          .Builder()
          .url(LATEST)
          .header("Accept", "application/vnd.github+json")
          .header("User-Agent", "IndexNotes")
          .build()
      return client.newCall(request).execute().use { response ->
        when {
          response.isSuccessful -> response.body.string()
          response.code == HTTP_NOT_FOUND -> null
          else -> throw IOException("HTTP ${response.code}")
        }
      }
    }

    override fun mayInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun install(release: AppRelease) {
      if (busy()) return
      work?.cancel()
      work = scope.launch { fetchAndInstall(release) }
    }

    internal suspend fun fetchAndInstall(release: AppRelease) {
      _state.value = UpdateState.Downloading(release, 0)
      try {
        val apk = download(release)
        installer.refusalOf(apk)?.let { throw Refused(it) }
        _state.value = UpdateState.Installing(release)
        installer.install(apk)
      } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        log.log("Mise à jour ${release.version} : ${error.message ?: error.javaClass.simpleName}")
        _state.value = UpdateState.Failed(UpdateProblem.NETWORK, release)
      } catch (refused: Refused) {
        folder().deleteRecursively()
        log.log("Mise à jour ${release.version} non installée : ${refused.problem}")
        _state.value = UpdateState.Failed(refused.problem, release)
      } finally {
        if (_state.value is UpdateState.Downloading) _state.value = UpdateState.Available(release)
      }
    }

    private suspend fun download(release: AppRelease): File =
      withContext(Dispatchers.IO) {
        val folder = folder()
        folder.deleteRecursively()
        folder.mkdirs()
        // the file, then its copy given to Android
        if (folder.usableSpace < release.size * 2) throw Refused(UpdateProblem.NO_SPACE)
        val apk = File(folder, "IndexNotes.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val request =
          Request
            .Builder()
            .url(release.url)
            .header("User-Agent", "IndexNotes")
            .build()
        val call = client.newCall(request).also { receiving = it }
        call.execute().use { response ->
          if (response.isSuccessful.not()) throw IOException("HTTP ${response.code}")
          val input = response.body.byteStream()
          val buffer = ByteArray(BUFFER)
          var received = 0L
          apk.outputStream().use { output ->
            while (true) {
              ensureActive()
              val read = input.read(buffer)
              if (read < 0) break
              received += read
              if (received > release.size) break
              digest.update(buffer, 0, read)
              output.write(buffer, 0, read)
              _state.value = UpdateState.Downloading(release, (received * 100 / release.size).toInt())
            }
          }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (sha256 != release.sha256) {
          folder.deleteRecursively()
          throw Refused(UpdateProblem.DAMAGED)
        }
        apk
      }

    /** The file received can't be installed. */
    private class Refused(
      val problem: UpdateProblem,
    ) : Exception(problem.name)

    /** The answer of Android, after its question to the user. */
    internal fun onInstallEnded(
      cancelled: Boolean,
      reason: String?,
    ) {
      folder().deleteRecursively()
      val release = _state.value.release ?: known() ?: return
      if (cancelled) {
        _state.value = UpdateState.Available(release)
        announcer.announce(context.getString(R.string.update_cancelled))
      } else {
        log.log("Mise à jour ${release.version} refusée par Android : $reason")
        _state.value = UpdateState.Failed(UpdateProblem.REFUSED, release)
      }
    }

    override fun cancel() {
      if (_state.value !is UpdateState.Downloading) return
      work?.cancel()
      // a silent network would hold it for a minute
      receiving?.cancel()
      announcer.announce(context.getString(R.string.update_cancelled))
    }

    private fun folder() = File(context.cacheDir, "update")

    private companion object {
      const val KEY_AUTOMATIC = "automatic"
      const val KEY_PUT_OFF = "putOff"
      const val KEY_NEXT = "next"
      const val KEY_ANSWER = "answer"
      const val KEY_SAID = "said"
      const val KEY_VERSION = "version"
      const val HOUR_MS = 60L * 60 * 1000
      const val DAY_MS = 24 * HOUR_MS
      const val QUIET_MS = 3_000L
      const val HTTP_NOT_FOUND = 404
      const val BUFFER = 64 * 1024
    }
  }
