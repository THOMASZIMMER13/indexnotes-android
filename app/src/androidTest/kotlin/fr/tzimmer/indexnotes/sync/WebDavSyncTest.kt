package fr.tzimmer.indexnotes.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.sync.DriveException
import fr.tzimmer.indexnotes.data.sync.StoreChanged
import fr.tzimmer.indexnotes.data.sync.WebDavSettings
import fr.tzimmer.indexnotes.data.sync.WebDavStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The same sync through a WebDAV server. */
@RunWith(AndroidJUnit4::class)
class WebDavSyncTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val time = TestClock()
  private val server = MiniWebDav()
  private val a = FakeDevice(context, "dav-a", time)
  private val b = FakeDevice(context, "dav-b", time)

  @After
  fun close() {
    a.close()
    b.close()
  }

  private suspend fun syncAll() =
    repeat(3) {
      a.sync(server.store())
      b.sync(server.store())
    }

  @Test
  fun everythingTravels() =
    runBlocking {
      (server.store() as WebDavStore).check()
      assertTrue(server.fileNames().isEmpty())
      a.vault.create()
      val folder = a.notes.createFolder("Travail", null)
      val id = a.write("Courses", "Pain", folder)
      a.attach(id, "contrat signé, version finale.pdf", "contenu\nsur deux lignes")
      val locked = a.write("Portail", "1234")
      a.notes.setLocked(locked, true)
      a.attach(locked, "photo.jpg", "image")
      a.sync(server.store())
      b.sync(server.store())
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      syncAll()

      assertEquals("Pain", b.note(id)?.body)
      assertEquals(folder, b.note(id)?.folderId)
      assertEquals(mapOf("contrat signé, version finale.pdf" to "contenu\nsur deux lignes"), b.attached(id))
      assertEquals("1234", b.note(locked)?.body)
      assertEquals(mapOf("photo.jpg" to "image"), b.attached(locked))
      assertFalse(server.texts().any { "1234" in it || "image" in it })
      // short enough for an encrypted Synology folder, nothing left over
      assertTrue(server.fileNames().all { it.length <= 143 && it.startsWith(".").not() })

      b.edit(id, "Pain, lait")
      a.notes.deleteNote(locked)
      a.notes.purgeNote(locked)
      syncAll()
      assertEquals("Pain, lait", a.note(id)?.body)
      assertNull(b.note(locked))
      assertEquals(1, server.kinds()["note"])
      assertEquals(1, server.kinds()["attachment"])
    }

  @Test
  fun aLatePhoneRefillingAnEmptiedServerErasesNothingRecent() =
    runBlocking {
      val id = a.write("Liste", "ancien")
      syncAll()
      b.edit(id, "ancien et récent")
      b.sync(server.store())
      server.wipe()
      a.sync(server.store())
      syncAll()
      for (phone in listOf(a, b)) assertEquals("ancien et récent", phone.note(id)?.body)

      b.notes.deleteNote(id)
      b.sync(server.store())
      server.wipe()
      a.sync(server.store())
      syncAll()
      for (phone in listOf(a, b)) assertTrue(phone.visible().isEmpty())
    }

  @Test
  fun aTextSentBeforeTheServerWasEmptiedStaysInTheVersions() =
    runBlocking {
      val id = a.write("Liste", "un\nligne\nfin")
      syncAll()
      // a never sent its change when the server is emptied, b did
      a.notes.deleteNote(id)
      b.edit(id, "un\ndeux\nfin")
      b.sync(server.store())
      server.wipe()
      a.sync(server.store())
      syncAll()
      val held =
        b.all().map { it.body } +
          b.db
            .noteVersionDao()
            .observe(id)
            .first()
            .map { it.body }
      assertTrue(held.any { "deux" in it })
    }

  @Test
  fun aNoteLockedAfterItsFirstSyncIsReplacedOnTheServer() =
    runBlocking {
      a.vault.create()
      val id = a.write("Portail", "1234")
      a.attach(id, "photo.jpg", "image")
      a.sync(server.store())
      a.notes.setLocked(id, true)
      a.sync(server.store())
      assertFalse(server.texts().any { "1234" in it || "image" in it })
      assertEquals(1, server.kinds()["note"])
      assertEquals(1, server.kinds()["attachment"])
      b.sync(server.store())
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      syncAll()
      assertEquals("1234", b.note(id)?.body)
      assertEquals(mapOf("photo.jpg" to "image"), b.attached(id))
    }

  @Test
  fun aQuietSyncIsOneRequest() =
    runBlocking {
      a.write("Courses", "Pain")
      a.sync(server.store())
      a.sync(server.store())
      server.requests = 0
      a.sync(server.store(), full = false)
      assertEquals(1, server.requests)
    }

  @Test
  fun aFileChangedOutsideTheAppIsRepaired() =
    runBlocking {
      val id = a.write("Courses", "Pain")
      a.sync(server.store())
      a.engine.requestCheck()
      a.sync(server.store())
      assertTrue(a.journal().toString(), a.journal().any { "1 fichiers comparés, 0 modifiés" in it })
      assertEquals("Pain", a.note(id)?.body)
    }

  @Test
  fun goingFromDriveToAServerAndBackLosesNothing() =
    runBlocking {
      val drive = FakeDrive()
      val id = a.write("Courses", "Pain")
      a.attach(id, "memo.aac", "son")
      a.sync(drive)
      a.prefs.accountToCheck = true
      a.sync(server.store())
      a.edit(id, "Pain, lait")
      a.sync(server.store())
      b.sync(server.store())
      b.sync(server.store())
      assertEquals("Pain, lait", b.note(id)?.body)
      assertEquals(mapOf("memo.aac" to "son"), b.attached(id))
      a.prefs.accountToCheck = true
      a.sync(drive)
      assertTrue(drive.texts().any { "Pain, lait" in it })
      assertEquals(1, a.visible().size)
    }

  @Test
  fun aSharedFolderOfDriveIsSyncedLikeTheOthersOnAServer() =
    runBlocking {
      val drive = FakeDrive()
      val folder = a.notes.createFolder("Famille", null)
      val id = a.write("Courses", "Pain", folder)
      a.sync(drive)
      a.shared.create(drive, drive.root(), folder)
      a.sync(drive)
      a.prefs.accountToCheck = true
      a.sync(server.store())
      b.sync(server.store())
      assertEquals("Pain", b.note(id)?.body)
      // the sharing is still there for the day Drive comes back
      assertEquals(1, a.prefs.shares.size)
    }

  @Test
  fun aWrongPasswordIsRefused() {
    val wrong = server.storeAs(server.account.copy(password = "faux"))
    val error = assertThrows(DriveException::class.java) { runBlocking { wrong.check() } }
    assertEquals(401, error.code)
  }

  /** Two phones syncing at the very same time, again and again: nothing written is lost. */
  @Test
  fun twoPhonesAtTheSameTimeLoseNothing() =
    runBlocking {
      val id = a.write("Liste", (1..8).joinToString("\n") { "ligne $it" })
      syncAll()
      val written = mutableSetOf<String>()
      repeat(15) { round ->
        for ((index, phone) in listOf(a, b).withIndex()) {
          val word = "mot$round$index"
          written += word
          phone.edit(id, requireNotNull(phone.note(id)).body + "\n$word")
          phone.write("Note $word", word)
        }
        listOf(a, b)
          .map { phone ->
            async(Dispatchers.IO) {
              repeat(5) {
                try {
                  phone.sync(server.store())
                  return@async
                } catch (error: StoreChanged) {
                  // the app starts over in the same way
                }
              }
            }
          }.awaitAll()
      }
      syncAll()
      syncAll()
      for (phone in listOf(a, b)) {
        val versions = phone.all().flatMap { phone.versionsOf(it.id) }
        val held = (phone.visible().map { it.body } + versions).joinToString("\n")
        assertEquals(emptyList<String>(), written.filterNot { it in held })
      }
      assertEquals(a.visible().map { it.id to it.body }.toSet(), b.visible().map { it.id to it.body }.toSet())
    }

  @Test
  fun anAddressIsMadeUsableOrRefused() {
    assertEquals("https://nas.fr:5006/home", WebDavSettings.cleanAddress(" nas.fr:5006/home/ "))
    assertEquals("https://nas.fr/a%20b", WebDavSettings.cleanAddress("https://moi:secret@nas.fr/a b?x=1#y"))
    assertNull(WebDavSettings.cleanAddress("http://nas.fr/home"))
    assertNull(WebDavSettings.cleanAddress(""))
    assertNull(WebDavSettings.cleanAddress("pas une adresse"))
  }
}
