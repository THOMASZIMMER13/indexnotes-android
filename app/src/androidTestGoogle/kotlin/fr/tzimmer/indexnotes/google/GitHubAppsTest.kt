package fr.tzimmer.indexnotes.google

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.apps.OtherAppState
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** The other apps, with a pretend GitHub and a pretend Android. */
@RunWith(AndroidJUnit4::class)
class GitHubAppsTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val apk = ByteArray(200_000) { (it % 251).toByte() }
  private var sent = apk
  private var offline = false
  private var latest = "v1.1.0"
  private var refusal: UpdateProblem? = null
  private val asked = mutableListOf<String>()
  private val installed = mutableMapOf<String, ByteArray>()

  private val client =
    OkHttpClient
      .Builder()
      .addInterceptor { chain ->
        val request = chain.request()
        asked += request.method + " " + request.url
        if (offline) throw IOException("offline")
        val address = request.url.toString()
        val isPage = address.endsWith("/releases/latest")
        Response
          .Builder()
          .request(if (isPage) request.newBuilder().url(address.replace("latest", "tag/$latest")).build() else request)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("")
          .header("Content-Length", apk.size.toString())
          .body((if (request.method == "HEAD") ByteArray(0) else sent).toResponseBody())
          .build()
      }.build()

  private val installer =
    object : UpdateInstaller {
      override fun refusalOf(apk: File) = UpdateProblem.NOT_OURS

      override fun refusalOf(
        apk: File,
        app: OtherApp,
      ) = refusal

      override fun install(
        apk: File,
        packageName: String,
      ) {
        installed[packageName] = apk.readBytes()
      }
    }

  private val apps = GitHubApps(context, client, Announcer(), AppLog(context), installer)

  private fun stateOf(app: OtherApp) = apps.states.value.getValue(app)

  @Test
  fun nothingIsAskedToTheNetworkToShowTheList() {
    apps.refresh()
    assertTrue(asked.isEmpty())
    assertEquals(OtherApp.entries.toSet(), apps.states.value.keys)
  }

  @Test
  fun theSizeIsToldFirstThenTheAppIsInstalled() =
    runBlocking {
      for (app in listOf(OtherApp.LISIO, OtherApp.JELLYACCESS, OtherApp.XFILES)) {
        apps.find(app)
        assertEquals(OtherAppState.Found(apk.size.toLong()), stateOf(app))
        assertFalse(asked.any { it.startsWith("GET") && app.page in it })
        apps.fetchAndInstall(app)
        assertEquals(OtherAppState.Installing, stateOf(app))
        assertArrayEquals(apk, installed[app.packageName])
        apps.onInstallEnded(app, installed = true, cancelled = false, reason = null)
        assertEquals(OtherAppState.Installed, stateOf(app))
      }
      assertTrue(File(context.cacheDir, "apps").exists().not())
    }

  @Test
  fun givingUpBeforeTheDownloadLeavesNothing() =
    runBlocking {
      apps.find(OtherApp.LISIO)
      apps.giveUp(OtherApp.LISIO)
      assertEquals(OtherAppState.Absent, stateOf(OtherApp.LISIO))
      apps.fetchAndInstall(OtherApp.LISIO)
      assertTrue(installed.isEmpty())
    }

  @Test
  fun aWrongFileIsNeverInstalled() =
    runBlocking {
      for (other in listOf(apk.copyOf(1000), apk + 1, ByteArray(0))) {
        sent = other
        apps.find(OtherApp.LISIO)
        apps.fetchAndInstall(OtherApp.LISIO)
        assertEquals(OtherAppState.Failed(UpdateProblem.DAMAGED), stateOf(OtherApp.LISIO))
      }
      sent = apk
      refusal = UpdateProblem.NOT_OURS
      apps.find(OtherApp.LISIO)
      apps.fetchAndInstall(OtherApp.LISIO)
      assertEquals(OtherAppState.Failed(UpdateProblem.NOT_OURS), stateOf(OtherApp.LISIO))
      assertTrue(installed.isEmpty())
      assertTrue(File(context.cacheDir, "apps").exists().not())
    }

  @Test
  fun whatGoesWrongIsSaidAndCanBeTriedAgain() =
    runBlocking {
      offline = true
      apps.find(OtherApp.LISIO)
      assertEquals(OtherAppState.Failed(UpdateProblem.NETWORK), stateOf(OtherApp.LISIO))
      offline = false
      latest = "essai"
      apps.find(OtherApp.XFILES)
      assertEquals(OtherAppState.Failed(UpdateProblem.NOTHING_PUBLISHED), stateOf(OtherApp.XFILES))
      apps.find(OtherApp.LISIO)
      assertEquals(OtherAppState.Found(apk.size.toLong()), stateOf(OtherApp.LISIO))
      apps.fetchAndInstall(OtherApp.LISIO)
      apps.onInstallEnded(OtherApp.LISIO, installed = false, cancelled = true, reason = null)
      assertEquals(OtherAppState.Absent, stateOf(OtherApp.LISIO))
      apps.onInstallEnded(OtherApp.LISIO, installed = false, cancelled = false, reason = "conflict")
      assertEquals(OtherAppState.Failed(UpdateProblem.REFUSED), stateOf(OtherApp.LISIO))
    }
}
