package fr.tzimmer.indexnotes.google

import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.apps.OtherAppState
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.data.apps.presenceOf
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the latest APK of [app] is. XFiles names its files after the version ([tag]) and the
 * processor; not the API of GitHub, which answers 60 times an hour for one address.
 */
internal fun addressOf(
  app: OtherApp,
  tag: String?,
  processors: List<String>,
): String =
  when (app) {
    OtherApp.XFILES -> {
      val version = requireNotNull(tag).removePrefix("v")
      val processor =
        processors.firstNotNullOfOrNull {
          when (it) {
            "arm64-v8a" -> "-arm64"
            "armeabi-v7a" -> "-armv7"
            "x86_64" -> "-x86_64"
            else -> null
          }
        }
      "${app.page}/releases/download/$tag/xfiles-$version${processor.orEmpty()}.apk"
    }

    OtherApp.LISIO -> {
      "${app.page}/releases/latest/download/Lisio.apk"
    }

    OtherApp.JELLYACCESS -> {
      "${app.page}/releases/download/android-latest/app-release.apk"
    }
  }

/** The tag in the address of a release (".../releases/tag/v1.1.0"); null for any other page. */
internal fun tagIn(
  app: OtherApp,
  address: String,
): String? = address.removePrefix("${app.page}/releases/tag/").takeIf { it != address && TAG.matches(it) }

private val TAG = Regex("""v\d+\.\d+\.\d+""")

/** Installs the other apps from their releases on GitHub, after a question, then Android's own. */
@Singleton
class GitHubApps
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    client: OkHttpClient,
    private val announcer: Announcer,
    private val log: AppLog,
    private val installer: UpdateInstaller,
  ) : OtherApps {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val download = ApkDownload(client)
    private var work: Job? = null

    // the address found with the size: the file asked about is the one downloaded
    private val addresses = mutableMapOf<OtherApp, String>()

    override val installsThem = true

    private val _states = MutableStateFlow(OtherApp.entries.associateWith { presenceOf(context, it) })
    override val states: StateFlow<Map<OtherApp, OtherAppState>> = _states.asStateFlow()

    private fun set(
      app: OtherApp,
      state: OtherAppState,
    ) = _states.update { it + (app to state) }

    override fun refresh() =
      _states.update { states ->
        states.mapValues { (app, state) ->
          when (state) {
            OtherAppState.Absent, OtherAppState.Installed, OtherAppState.Unsupported -> presenceOf(context, app)
            else -> if (presenceOf(context, app) == OtherAppState.Installed) OtherAppState.Installed else state
          }
        }
      }

    override fun mayInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    private fun busy() = _states.value.values.any { it is OtherAppState.Downloading || it == OtherAppState.Looking }

    override fun look(app: OtherApp) {
      if (busy()) return
      work = scope.launch { find(app) }
    }

    internal suspend fun find(app: OtherApp) =
      guarded(app) {
        set(app, OtherAppState.Looking)
        val tag =
          if (app == OtherApp.XFILES) {
            tagIn(app, download.destinationOf("${app.page}/releases/latest")) ?: throw Refused(UpdateProblem.NOTHING_PUBLISHED)
          } else {
            null
          }
        val address = addressOf(app, tag, Build.SUPPORTED_ABIS.toList())
        val size = download.sizeOf(address)
        addresses[app] = address
        set(app, OtherAppState.Found(size))
      }

    override fun giveUp(app: OtherApp) {
      if (_states.value[app] is OtherAppState.Found) set(app, presenceOf(context, app))
    }

    override fun install(app: OtherApp) {
      if (busy()) return
      work = scope.launch { fetchAndInstall(app) }
    }

    internal suspend fun fetchAndInstall(app: OtherApp) {
      val size = (_states.value[app] as? OtherAppState.Found)?.size ?: return
      val address = addresses[app] ?: return
      guarded(app) {
        set(app, OtherAppState.Downloading(0))
        val apk = File(folder(), "${app.label}.apk")
        download.receive(address, apk, size, sha256 = null) { set(app, OtherAppState.Downloading(it)) }
        installer.refusalOf(apk, app)?.let { throw Refused(it) }
        set(app, OtherAppState.Installing)
        installer.install(apk, app.packageName)
      }
    }

    private suspend fun guarded(
      app: OtherApp,
      steps: suspend () -> Unit,
    ) {
      try {
        steps()
      } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        log.log("${app.label} : ${error.message ?: error.javaClass.simpleName}")
        set(app, OtherAppState.Failed(UpdateProblem.NETWORK))
      } catch (refused: Refused) {
        log.log("${app.label} non installé : ${refused.problem}")
        set(app, OtherAppState.Failed(refused.problem))
      } finally {
        val state = _states.value[app]
        // cancelled on the way
        if (state is OtherAppState.Downloading || state == OtherAppState.Looking) set(app, presenceOf(context, app))
        // Android has its own copy from here
        if (state !is OtherAppState.Found) folder().deleteRecursively()
      }
    }

    /** The answer of Android, after its question to the user. */
    internal fun onInstallEnded(
      app: OtherApp,
      installed: Boolean,
      cancelled: Boolean,
      reason: String?,
    ) {
      when {
        installed -> {
          set(app, OtherAppState.Installed)
          announcer.announce(context.getString(R.string.other_app_installed, app.label))
        }

        cancelled -> {
          set(app, presenceOf(context, app))
          announcer.announce(context.getString(R.string.other_app_cancelled))
        }

        else -> {
          log.log("${app.label} refusé par Android : $reason")
          set(app, OtherAppState.Failed(UpdateProblem.REFUSED))
        }
      }
    }

    override fun cancel() {
      if (busy().not()) return
      work?.cancel()
      download.stop()
      announcer.announce(context.getString(R.string.other_app_cancelled))
    }

    private fun folder() = File(context.cacheDir, "apps")
  }
