package fr.tzimmer.indexnotes.google

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.data.update.UpdateState
import fr.tzimmer.indexnotes.data.update.release
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** The updates, with a pretend GitHub and a pretend Android. */
@RunWith(AndroidJUnit4::class)
class GitHubUpdatesTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val apk = ByteArray(300_000) { (it % 251).toByte() }
  private var asked = 0
  private var code = 200
  private var offline = false
  private var answer = release("v0.3.1")
  private var sent = apk
  private var now = 1_800_000_000_000
  private val installed = mutableListOf<ByteArray>()
  private var refusal: UpdateProblem? = null

  private val client =
    OkHttpClient
      .Builder()
      .addInterceptor { chain ->
        val request = chain.request()
        if (offline) throw IOException("offline")
        val isApk = request.url.toString().startsWith(RELEASES)
        if (isApk.not()) {
          assertEquals(LATEST, request.url.toString())
          asked++
        }
        Response
          .Builder()
          .request(request)
          .protocol(Protocol.HTTP_1_1)
          .code(if (isApk) 200 else code)
          .message("")
          .body(if (isApk) sent.toResponseBody() else answer.toResponseBody())
          .build()
      }.build()

  private val installer =
    object : UpdateInstaller {
      override fun refusalOf(apk: File) = refusal

      override fun refusalOf(
        apk: File,
        app: OtherApp,
      ) = UpdateProblem.NOT_OURS

      override fun install(
        apk: File,
        packageName: String,
      ) {
        assertEquals(context.packageName, packageName)
        installed += apk.readBytes()
      }
    }

  @Before
  fun forget() {
    context
      .getSharedPreferences("updates", Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
  }

  private fun release(
    tag: String,
    sha256: String? = sha256Hex(apk),
    url: String = "$RELEASES$tag/IndexNotes.apk",
  ): String {
    val release = JSONObject().put("version", tag.removePrefix("v")).put("notes", "- Du nouveau")
    if (sha256 != null) release.put("sha256", sha256)
    return release.put("size", apk.size).put("url", url).toString()
  }

  /** The app started again: what it kept is on the disk only. */
  private fun start(version: String = "0.3.0") =
    GitHubUpdates(context, client, Announcer(), AppLog(context), installer).apply {
      installedVersion = version
      clock = { now }
    }

  @Test
  fun aNewVersionIsFoundThenInstalledAsItWasPublished() =
    runBlocking {
      val updates = start()
      updates.openedNow()
      val found = requireNotNull(updates.state.value.release)
      assertEquals("0.3.1", found.version)
      assertEquals(listOf("Du nouveau"), found.notes)
      updates.fetchAndInstall(found)
      assertTrue(updates.state.value is UpdateState.Installing)
      assertArrayEquals(apk, installed.single())
    }

  @Test
  fun gitHubIsAskedOnceADayAtMost() =
    runBlocking {
      val updates = start()
      repeat(5) { updates.openedNow() }
      assertEquals(1, asked)
      // closed and opened again the same day: the version found is still proposed
      val again = start()
      again.openedNow()
      assertEquals(1, asked)
      assertEquals(
        "0.3.1",
        again.state.value.release
          ?.version,
      )
      now += 25 * 3_600_000L
      again.openedNow()
      assertEquals(2, asked)
      // the clock of the phone goes back a year
      now -= 365L * 24 * 3_600_000
      again.openedNow()
      assertEquals(3, asked)
    }

  @Test
  fun aVersionFoundByItselfIsProposedUntilItIsAnswered() =
    runBlocking {
      val updates = start()
      updates.openedNow()
      assertEquals("0.3.1", updates.proposed.value?.version)
      // closed before the window was seen: proposed again
      val again = start()
      again.openedNow()
      assertEquals("0.3.1", again.proposed.value?.version)
      again.proposalAnswered()
      assertNull(again.proposed.value)
      now += 25 * 3_600_000L
      val nextDay = start()
      nextDay.openedNow()
      assertNull(nextDay.proposed.value)
      assertEquals(
        "0.3.1",
        nextDay.state.value.release
          ?.version,
      )
      // the user asks: always proposed
      nextDay.look(asked = true)
      assertEquals("0.3.1", nextDay.proposed.value?.version)
      nextDay.proposalAnswered()
      // and a later version too
      answer = release("v0.3.2")
      now += 25 * 3_600_000L
      nextDay.openedNow()
      assertEquals("0.3.2", nextDay.proposed.value?.version)
    }

  @Test
  fun turnedOffItAsksNothingByItself() =
    runBlocking {
      start().setAutomatic(false)
      val updates = start()
      updates.openedNow()
      assertEquals(0, asked)
      updates.look(asked = true)
      assertEquals(
        "0.3.1",
        updates.state.value.release
          ?.version,
      )
    }

  @Test
  fun withoutNetworkNothingIsSaidUnlessAsked() =
    runBlocking {
      offline = true
      val updates = start()
      updates.openedNow()
      assertEquals(UpdateState.Idle, updates.state.value)
      updates.look(asked = true)
      assertEquals(UpdateState.Failed(UpdateProblem.NETWORK, null), updates.state.value)
      offline = false
      now += 3_700_000
      updates.openedNow()
      assertEquals(
        "0.3.1",
        updates.state.value.release
          ?.version,
      )
    }

  @Test
  fun nothingIsProposedWhenThereIsNothingNew() =
    runBlocking {
      for (tag in listOf("v0.3.0", "v0.2.9")) {
        answer = release(tag)
        val updates = start()
        updates.look(asked = true)
        assertEquals(UpdateState.UpToDate, updates.state.value)
      }
      code = 404
      val updates = start()
      updates.look(asked = true)
      assertEquals(UpdateState.Failed(UpdateProblem.NOTHING_PUBLISHED, null), updates.state.value)
    }

  @Test
  fun aReleaseThatCannotBeVerifiedIsIgnored() =
    runBlocking {
      val bad =
        listOf(
          release("v0.3.1", sha256 = null),
          release("v0.3.1", sha256 = "00"),
          release("v0.3.1", url = "https://github.com/autre/indexnotes-android/releases/download/v0.3.1/IndexNotes.apk"),
          release("v0.3.1", url = "http://github.com/THOMASZIMMER13/indexnotes-android/releases/download/v0.3.1/IndexNotes.apk"),
          "{}",
          "pas du JSON",
        )
      for (text in bad) {
        answer = text
        val updates = start()
        updates.look(asked = true)
        assertNull(text, updates.state.value.release)
      }
    }

  @Test
  fun aFileThatIsNotTheOneAnnouncedIsNeverInstalled() =
    runBlocking {
      val others = listOf(apk.copyOf().also { it[1000] = 0 }, apk.copyOf(1000), apk + 1, ByteArray(0))
      for (other in others) {
        sent = other
        val updates = start()
        updates.look(asked = true)
        updates.fetchAndInstall(requireNotNull(updates.state.value.release))
        assertEquals(UpdateProblem.DAMAGED, (updates.state.value as UpdateState.Failed).problem)
      }
      sent = apk
      refusal = UpdateProblem.NOT_OURS
      val updates = start()
      updates.look(asked = true)
      updates.fetchAndInstall(requireNotNull(updates.state.value.release))
      assertEquals(UpdateProblem.NOT_OURS, (updates.state.value as UpdateState.Failed).problem)
      assertTrue(installed.isEmpty())
      assertTrue(File(context.cacheDir, "update").exists().not())
    }

  @Test
  fun refusedInAndroidTheUpdateStaysAvailable() =
    runBlocking {
      val updates = start()
      updates.look(asked = true)
      updates.fetchAndInstall(requireNotNull(updates.state.value.release))
      updates.onInstallEnded(cancelled = true, reason = null)
      assertTrue(updates.state.value is UpdateState.Available)
    }

  @Test
  fun onceInstalledItIsNoLongerProposed() =
    runBlocking {
      start().openedNow()
      val updated = start("0.3.1")
      updated.openedNow()
      assertNull(updated.state.value.release)
    }
}
