package fr.tzimmer.indexnotes.sync

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.repository.NoteContent
import fr.tzimmer.indexnotes.data.sync.DriveApi
import fr.tzimmer.indexnotes.data.sync.DriveException
import fr.tzimmer.indexnotes.domain.TOMBSTONE_DAYS
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.random.Random

/**
 * Several phones, one Drive: the app's real sync, from the database to the files. Whatever is
 * lost, interrupted, deleted or done at the same time, nothing the user wrote disappears.
 */
@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val time = TestClock()
  private val devices = mutableListOf<FakeDevice>()
  private val drive = FakeDrive()

  private fun device(
    name: String,
    drift: Long = 0L,
  ) = FakeDevice(context, name, time, drift).also { devices += it }

  private val a = device("a")
  private val b = device("b")

  @After
  fun close() = devices.forEach { it.close() }

  private suspend fun syncAll(vararg phones: FakeDevice = arrayOf(a, b)) = repeat(3) { phones.forEach { it.sync(drive) } }

  // --- the ordinary days

  @Test
  fun aNoteItsFolderAndItsFileTravel() =
    runBlocking {
      val folder = a.notes.createFolder("Travail", null)
      val id = a.write("Courses", "Pain", folder)
      a.attach(id, "memo.m4a", "son")
      syncAll()

      assertEquals("Pain", b.note(id)?.body)
      assertEquals(folder, b.note(id)?.folderId)
      assertEquals(mapOf("memo.m4a" to "son"), b.attached(id))

      b.edit(id, "Pain, lait")
      syncAll()
      assertEquals("Pain, lait", a.note(id)?.body)
    }

  @Test
  fun aQuietSyncIsOneSmallRequest() =
    runBlocking {
      a.write("Courses", "Pain")
      a.sync(drive)
      a.sync(drive, full = false)
      drive.requests = 0
      a.sync(drive, full = false)
      assertEquals(1, drive.requests)
    }

  @Test
  fun aFileRemovedByHandDisappearsEverywhere() =
    runBlocking {
      val id = a.write("Courses", "Pain")
      a.attach(id, "un", "1")
      a.attach(id, "deux", "2")
      syncAll()
      val gone =
        b.db
          .attachmentDao()
          .getForNote(id)
          .single { it.name == "un" }
          .id
      b.attachments.remove(gone)
      syncAll()
      assertEquals(mapOf("deux" to "2"), a.attached(id))
      assertEquals(mapOf("deux" to "2"), b.attached(id))
      assertEquals(1, drive.kinds()["attachment"])
    }

  // --- C1: something missing on Drive is sent again

  @Test
  fun erasingTheDriveFolderLosesNothing() =
    runBlocking {
      a.vault.create()
      val id = a.write("Courses", "Pain")
      val locked = a.write("Secret", "Code du portail")
      a.notes.setLocked(locked, true)
      a.attach(id, "memo.m4a", "son")
      a.attach(locked, "photo.jpg", "image")
      a.sync(drive)
      val code = requireNotNull(a.vault.recoveryCode())

      drive.wipe()
      a.sync(drive)

      assertEquals(mapOf("memo.m4a" to "son"), a.attached(id))
      assertEquals(mapOf("photo.jpg" to "image"), a.attached(locked))
      // a new phone gets everything back, the vault key included
      b.sync(drive)
      assertTrue(b.vault.unlock(code))
      syncAll()
      assertEquals("Pain", b.note(id)?.body)
      assertEquals("Code du portail", b.note(locked)?.body)
      assertEquals(mapOf("memo.m4a" to "son"), b.attached(id))
      assertEquals(mapOf("photo.jpg" to "image"), b.attached(locked))
    }

  @Test
  fun aLatePhoneRefillingAnEmptiedDriveErasesNoRecentText() =
    runBlocking {
      val id = a.write("Liste", "ancien")
      syncAll()
      b.edit(id, "ancien et récent")
      b.sync(drive)
      drive.wipe()
      // a never saw b's change, and is the first to come back
      a.sync(drive)
      syncAll()
      for (phone in listOf(a, b)) assertEquals("ancien et récent", phone.note(id)?.body)

      // the same, but the late phone also wrote something: the replaced text stays in the versions
      b.edit(id, "ancien, récent et neuf")
      b.sync(drive)
      drive.wipe()
      a.edit(id, "autre")
      a.sync(drive)
      syncAll()
      val versions =
        b.db
          .noteVersionDao()
          .observe(id)
          .first()
      assertTrue(b.visible().any { "neuf" in it.body } || versions.any { "neuf" in it.body })
    }

  // --- C2: deleted for good means everywhere, and for good

  @Test
  fun aNoteDeletedForGoodDoesNotComeBack() =
    runBlocking {
      val id = a.write("Vieux", "Texte")
      a.attach(id, "memo.m4a", "son")
      syncAll()
      a.notes.deleteNote(id)
      syncAll()
      assertNotNull(b.note(id)?.deletedAt)

      a.notes.purgeNote(id)
      a.sync(drive)
      b.sync(drive)
      syncAll()

      assertNull(a.note(id))
      assertNull(b.note(id))
      assertTrue(
        b.db
          .attachmentDao()
          .getAll()
          .isEmpty(),
      )
      assertTrue(
        a.db
          .attachmentDao()
          .getAll()
          .isEmpty(),
      )
      assertNull(drive.kinds()["note"])
      assertNull(drive.kinds()["attachment"])
    }

  @Test
  fun aPhoneThatNeverSawTheTrashErasesTheNoteToo() =
    runBlocking {
      val id = a.write("Vieux", "Texte")
      syncAll()
      // b stays off while a deletes the note, then empties its trash
      a.notes.deleteNote(id)
      a.sync(drive)
      a.notes.purgeNote(id)
      a.sync(drive)

      syncAll()
      assertNull(a.note(id))
      assertNull(b.note(id))
      assertNull(drive.kinds()["note"])
    }

  @Test
  fun aNoteThatReceivedAFileElsewhereSurvivesItsDeletion() =
    runBlocking {
      for (sentFirst in listOf(true, false)) {
        val id = a.write("Projet", "Début $sentFirst")
        syncAll()
        b.attach(id, "plan.pdf", "important")
        if (sentFirst) b.sync(drive)
        a.notes.deleteNote(id)
        a.notes.purgeNote(id)
        a.sync(drive)
        syncAll()
        syncAll()
        for (phone in listOf(a, b)) {
          assertEquals("Début $sentFirst", phone.note(id)?.body)
          assertEquals(mapOf("plan.pdf" to "important"), phone.attached(id))
        }
      }
    }

  @Test
  fun aNoteBeingWrittenWhenItIsDeletedElsewhereKeepsItsText() =
    runBlocking {
      val id = a.write("Projet", "Début")
      syncAll()
      a.notes.deleteNote(id)
      a.notes.purgeNote(id)
      a.sync(drive)
      b.sync(drive)
      assertNull(b.note(id))
      // the editor was open on b: its next save arrives after the deletion
      b.notes.updateNote(id, "Projet", "Début et suite", NoteContent("Projet", "Début"))
      syncAll()
      for (phone in listOf(a, b)) assertEquals("Début et suite", phone.visible().single().body)
    }

  @Test
  fun aNoteEditedElsewhereSurvivesItsDeletion() =
    runBlocking {
      val id = a.write("Projet", "Début")
      syncAll()
      b.edit(id, "Début et suite")
      a.notes.deleteNote(id)
      a.sync(drive)
      a.notes.purgeNote(id)
      a.sync(drive)

      syncAll()
      syncAll()
      assertEquals("Début et suite", b.visible().single().body)
      assertEquals("Début et suite", a.visible().single().body)
    }

  @Test
  fun aNoteEditedOnDriveBeforeThePurgeIsKnownSurvives() =
    runBlocking {
      val id = a.write("Projet", "Début")
      syncAll()
      a.notes.deleteNote(id)
      a.notes.purgeNote(id)
      // b sends its change before a has said anything
      b.edit(id, "Début et suite")
      b.sync(drive)

      syncAll()
      assertEquals("Début et suite", a.visible().single().body)
      assertEquals("Début et suite", b.visible().single().body)
    }

  @Test
  fun aFolderDeletedForGoodDoesNotComeBack() =
    runBlocking {
      val folder = a.notes.createFolder("Vieux", null)
      val id = a.write("Dedans", "Texte", folder)
      syncAll()
      a.notes.deleteFolder(folder)
      syncAll()
      a.notes.purgeFolder(folder)
      syncAll()
      for (phone in listOf(a, b)) {
        assertNull(phone.db.folderDao().get(folder))
        assertNull(phone.note(id))
      }
      assertNull(drive.kinds()["folder"])
    }

  @Test
  fun aDeletedFolderThatStillHoldsANoteIsKept() =
    runBlocking {
      val folder = a.notes.createFolder("Vieux", null)
      syncAll()
      val id = b.write("Dedans", "Texte", folder)
      a.notes.deleteFolder(folder)
      a.sync(drive)
      a.notes.purgeFolder(folder)
      a.sync(drive)
      syncAll()
      syncAll()
      for (phone in listOf(a, b)) {
        assertEquals("Texte", phone.note(id)?.body)
        assertEquals(folder, phone.note(id)?.folderId)
      }
    }

  @Test
  fun aRestoredBackupBringsADeletedNoteBack() =
    runBlocking {
      val id = a.write("Vieux", "Texte")
      syncAll()
      val saved = requireNotNull(a.note(id))
      a.notes.deleteNote(id)
      a.notes.purgeNote(id)
      a.db.noteDao().upsert(saved.copy(dirty = true, updatedAt = time.tick()))
      syncAll()
      assertEquals("Texte", a.visible().single().body)
      assertEquals("Texte", b.visible().single().body)
    }

  @Test
  fun tombstonesEndUpErased() =
    runBlocking {
      val id = a.write("Vieux", "Texte")
      a.attach(id, "memo.m4a", "son")
      syncAll()
      a.notes.deleteNote(id)
      a.notes.purgeNote(id)
      syncAll()
      b.notes.purgeNote(id)
      syncAll()
      assertTrue((drive.kinds()["purged"] ?: 0) > 0)
      time.tick((TOMBSTONE_DAYS + 1) * 24L * 60 * 60 * 1000)
      syncAll()
      assertTrue(drive.kinds().toString(), drive.files.isEmpty())
    }

  // --- C3: another account

  @Test
  fun anotherAccountReceivesEverythingAndDeletesNothing() =
    runBlocking {
      a.vault.create()
      val code = requireNotNull(a.vault.recoveryCode())
      val folder = a.notes.createFolder("Travail", null)
      val id = a.write("Courses", "Pain", folder)
      a.attach(id, "memo.m4a", "son")
      val locked = a.write("Secret", "Code")
      a.notes.setLocked(locked, true)
      a.sync(drive)

      val other = FakeDrive("autre@example.com")
      a.prefs.accountToCheck = true
      a.sync(other)
      a.sync(other)
      assertEquals(mapOf("memo.m4a" to "son"), a.attached(id))
      assertEquals(2, a.visible().size)

      b.sync(other)
      assertTrue(b.vault.unlock(code))
      b.sync(other)
      assertEquals("Pain", b.note(id)?.body)
      assertEquals("Code", b.note(locked)?.body)
      assertEquals(mapOf("memo.m4a" to "son"), b.attached(id))
    }

  @Test
  fun comingBackToTheFirstAccountKeepsTheNewestText() =
    runBlocking {
      val id = a.write("Courses", "Pain")
      a.sync(drive)
      a.prefs.accountToCheck = true
      val other = FakeDrive("autre@example.com")
      a.sync(other)
      a.edit(id, "Pain, lait")
      a.sync(other)
      a.prefs.accountToCheck = true
      a.sync(drive)
      assertEquals("Pain, lait", a.visible().single().body)
      assertTrue(drive.texts().any { "Pain, lait" in it })
    }

  // --- two changes at once

  @Test
  fun differentLinesAreMerged() =
    runBlocking {
      val id = a.write("Liste", "un\ndeux\ntrois\nquatre\ncinq")
      syncAll()
      a.edit(id, "UN\ndeux\ntrois\nquatre\ncinq")
      b.edit(id, "un\ndeux\ntrois\nquatre\nCINQ")
      syncAll()
      for (phone in listOf(a, b)) assertEquals("UN\ndeux\ntrois\nquatre\nCINQ", phone.visible().single().body)
    }

  @Test
  fun theSameLineKeepsBothVersions() =
    runBlocking {
      val id = a.write("Liste", "un")
      syncAll()
      a.edit(id, "chez a")
      b.edit(id, "chez b")
      syncAll()
      for (phone in listOf(a, b)) assertEquals(setOf("chez a", "chez b"), phone.visible().map { it.body }.toSet())
    }

  @Test
  fun pinningOnBothSidesIsNotAConflict() =
    runBlocking {
      val id = a.write("Liste", "un")
      syncAll()
      a.notes.setPinned(id, true)
      b.notes.setPinned(id, true)
      syncAll()
      assertEquals(1, a.visible().size)
      assertEquals(1, b.visible().size)
    }

  @Test
  fun aLateClockDoesNotHideAChange() =
    runBlocking {
      val late = device("late", drift = -86_400_000L)
      val id = a.write("Liste", "un")
      syncAll(a, late)
      late.edit(id, "deux")
      late.notes.setPinned(id, true)
      syncAll(a, late)
      assertEquals("deux", a.note(id)?.body)
      assertEquals(true, a.note(id)?.pinned)
    }

  @Test
  fun aTextWrittenDuringTheSyncIsNotOverwritten() =
    runBlocking {
      val id = a.write("Liste", "un\ndeux\ntrois")
      syncAll()
      b.edit(id, "un\ndeux\nTROIS")
      b.sync(drive)
      drive.onRead = {
        drive.onRead = null
        a.edit(id, "UN\ndeux\ntrois")
      }
      a.sync(drive)
      assertEquals("UN\ndeux\ntrois", a.note(id)?.body)
      syncAll()
      for (phone in listOf(a, b)) assertEquals("UN\ndeux\nTROIS", phone.visible().single().body)
    }

  // --- locked notes

  @Test
  fun aLockedNoteNeverLeavesReadable() =
    runBlocking {
      a.prefs.writeFormat2 = true
      a.vault.create()
      val id = a.write("Portail", "Le code est 1234")
      a.attach(id, "photo-du-code.jpg", "image secrete")
      a.sync(drive)
      assertTrue(drive.texts().any { "1234" in it })

      a.notes.setLocked(id, true)
      a.sync(drive)
      val everything = drive.texts() + drive.files.values.flatMap { it.properties.values }
      assertFalse(everything.any { "1234" in it || "Portail" in it || "image secrete" in it || "photo-du-code" in it })
      assertEquals(mapOf("photo-du-code.jpg" to "image secrete"), a.attached(id))
    }

  @Test
  fun aLockedNoteChangedOnBothSidesWaitsForTheKey() =
    runBlocking {
      a.vault.create()
      val id = a.write("Secret", "un")
      syncAll()
      a.notes.setLocked(id, true)
      a.edit(id, "deux")
      a.sync(drive)
      b.edit(id, "trois")
      repeat(3) { b.sync(drive) }
      // b cannot read Drive's version: its own stays, without a copy at each sync
      assertEquals("trois", b.visible().single().body)
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      syncAll()
      for (phone in listOf(a, b)) assertEquals(setOf("deux", "trois"), phone.visible().map { it.body }.toSet())
    }

  @Test
  fun twoKeysMadeAtTheSameMomentEndUpAsOne() =
    runBlocking {
      a.vault.create()
      val code = requireNotNull(a.vault.recoveryCode())
      val mine = a.write("Chez a", "secret a")
      a.notes.setLocked(mine, true)
      a.sync(drive)
      // b made its own key and sent it without seeing the one of a
      val alone = FakeDrive()
      b.vault.create()
      b.sync(alone)
      val other = alone.files.values.single { it.properties[DriveApi.PROP_KIND] == "vault" }
      drive.create(drive.root(), other.name, other.properties, String(other.content))
      val hers = b.write("Chez b", "secret b")
      b.notes.setLocked(hers, true)

      // the first sync finds a note it cannot read, the next one asks for the key of a
      repeat(2) { b.sync(drive) }
      assertEquals("secret b", b.note(hers)?.body)
      assertTrue(b.vault.unlock(code))
      b.notes.markLockedForUpload()
      syncAll()
      for (phone in listOf(a, b)) assertEquals(setOf("secret a", "secret b"), phone.visible().map { it.body }.toSet())
    }

  @Test
  fun anOldKeyFileLeftOnDriveNeverAsksForACode() =
    runBlocking {
      // an old key comes first on Drive, nothing is locked with it any more
      b.vault.create()
      b.sync(drive)
      val old = drive.files.values.single { it.properties[DriveApi.PROP_KIND] == "vault" }
      drive.wipe()
      a.vault.create()
      val id = a.write("Portail", "1234")
      a.notes.setLocked(id, true)
      a.sync(drive)
      drive.files["file-"] = FakeDrive.Stored("file-", old.name, old.properties, old.content, 1)
      repeat(3) { a.sync(drive) }
      assertTrue(a.vault.hasKey())
      assertEquals("1234", a.note(id)?.body)
    }

  @Test
  fun theNewDriveFormatIsAdoptedByTheOtherPhones() =
    runBlocking {
      a.vault.create()
      a.prefs.writeFormat2 = true
      val id = a.write("Portail", "1234")
      a.notes.setLocked(id, true)
      a.sync(drive)
      b.sync(drive)
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      syncAll()
      assertTrue(b.prefs.writeFormat2)
      b.edit(id, "5678")
      syncAll()
      assertFalse(drive.texts().any { "Portail" in it })
      assertEquals("5678", a.note(id)?.body)

      // turned off by hand on a phone: it stays so
      b.prefs.writeFormat2 = false
      a.edit(id, "9999")
      syncAll()
      assertFalse(b.prefs.writeFormat2)
    }

  // --- shared folders

  @Test
  fun aSharedFolderKeepsItsDeletions() =
    runBlocking {
      val folder = a.notes.createFolder("Famille", null)
      val id = a.write("Courses", "Pain", folder)
      val other = a.write("Idées", "Cadeaux", folder)
      a.sync(drive)
      a.shared.create(drive, drive.root(), folder)
      syncAll()
      assertEquals("Pain", b.note(id)?.body)

      a.notes.deleteNote(id)
      a.notes.purgeNote(id)
      syncAll()
      assertTrue(b.visible().none { it.id == id })
      assertEquals("Cadeaux", b.note(other)?.body)
      assertNull(a.note(id))
    }

  private suspend fun sharedFile() =
    drive.files.values
      .single { it.properties[DriveApi.PROP_KIND] == "shared" }
      .let { String(it.content) }

  @Test
  fun lockingANoteTakesItOutOfAReadableSharedFolder() =
    runBlocking {
      a.vault.create()
      val folder = a.notes.createFolder("Famille", null)
      val secret = a.write("Portail", "Le code est 1234", folder)
      val other = a.write("Idées", "Cadeaux", folder)
      a.sync(drive)
      a.shared.create(drive, drive.root(), folder)
      syncAll()
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      assertTrue("1234" in sharedFile())

      a.notes.setLocked(secret, true)
      // the other phone syncs in between
      a.sync(drive)
      b.sync(drive)
      syncAll()
      assertFalse("1234" in sharedFile())
      assertFalse(drive.texts().any { "1234" in it })
      for (phone in listOf(a, b)) {
        assertEquals("Le code est 1234", phone.note(secret)?.body)
        assertEquals(true, phone.note(secret)?.locked)
        assertNull(phone.note(secret)?.deletedAt)
        assertEquals(folder, phone.note(secret)?.folderId)
        assertEquals("Cadeaux", phone.note(other)?.body)
      }

      // unlocked, it is shared again
      a.notes.setLocked(secret, false)
      a.edit(secret, "Le code est 5678")
      syncAll()
      assertTrue("5678" in sharedFile())
      assertEquals("Le code est 5678", b.note(secret)?.body)
      assertEquals(2, a.visible().size)
      assertEquals(2, b.visible().size)
    }

  @Test
  fun aLockedNoteDoesNotEnterAFolderBeingShared() =
    runBlocking {
      a.vault.create()
      val folder = a.notes.createFolder("Famille", null)
      val secret = a.write("Portail", "Le code est 1234", folder)
      a.notes.setLocked(secret, true)
      a.sync(drive)
      a.shared.create(drive, drive.root(), folder)
      syncAll()
      assertFalse(drive.texts().any { "1234" in it })
      assertEquals("Le code est 1234", a.note(secret)?.body)
      assertTrue(b.vault.unlock(requireNotNull(a.vault.recoveryCode())))
      syncAll()
      assertEquals("Le code est 1234", b.note(secret)?.body)
      assertEquals(folder, b.note(secret)?.folderId)
    }

  @Test
  fun anotherPersonNoLongerSeesANoteThatWasLocked() =
    runBlocking {
      a.vault.create()
      val folder = a.notes.createFolder("Famille", null)
      val secret = a.write("Portail", "Le code est 1234", folder)
      a.sync(drive)
      val share = a.shared.create(drive, drive.root(), folder)
      a.sync(drive)
      // someone else: another account, whose own Drive only knows the shared file
      val theirs = GuestDrive(drive, share.fileId)
      b.shared.join(theirs, share.fileId)
      b.sync(theirs)
      assertEquals("Le code est 1234", b.note(secret)?.body)

      a.notes.setLocked(secret, true)
      repeat(2) { a.sync(drive) }
      b.sync(theirs)
      assertTrue(b.visible().none { it.id == secret })
      b.sync(theirs)
      repeat(2) { a.sync(drive) }
      assertNull(a.note(secret)?.deletedAt)
      assertEquals("Le code est 1234", a.note(secret)?.body)
    }

  @Test
  fun leavingASharedFolderKeepsWhatWasNeverShared() =
    runBlocking {
      val folder = a.notes.createFolder("Famille", null)
      val shared = a.write("Idées", "Cadeaux", folder)
      a.sync(drive)
      val share = a.shared.create(drive, drive.root(), folder)
      a.sync(drive)
      val theirs = GuestDrive(drive, share.fileId)
      b.shared.join(theirs, share.fileId)
      val own = b.write("À moi", "Privé", folder)
      b.notes.setLocked(own, true)
      b.sync(theirs)
      b.shared.leave(b.prefs.shares.single())
      assertNull(b.note(shared))
      assertEquals("Privé", b.note(own)?.body)
      assertNull(b.note(own)?.folderId)
    }

  // --- files joined to notes

  @Test
  fun aNoteThatOnlyHoldsAVoiceNoteIsKeptAndTravels() =
    runBlocking {
      val id = a.notes.createNote(null)
      a.attach(id, "memo.aac", "son")
      a.notes.discardIfEmpty(id)
      syncAll()
      for (phone in listOf(a, b)) assertEquals(mapOf("memo.aac" to "son"), phone.attached(id))

      val empty = a.notes.createNote(null)
      a.notes.discardIfEmpty(empty)
      assertNull(a.note(empty))
    }

  @Test
  fun aFileThatDriveRefusesDoesNotStopTheOthers() =
    runBlocking {
      val id = a.write("Courses", "Pain")
      a.attach(id, "refusé", "x")
      a.attach(id, "accepté", "y")
      drive.refused = "refusé"
      syncAll()
      assertEquals(mapOf("accepté" to "y"), b.attached(id))
      drive.refused = null
      syncAll()
      assertEquals(mapOf("accepté" to "y", "refusé" to "x"), b.attached(id))
    }

  @Test
  fun aBackupBringsEverythingBackOnAnotherPhone() =
    runBlocking {
      val folder = a.notes.createFolder("Travail", null)
      val id = a.write("Courses", "Pain", folder)
      a.edit(id, "Pain, lait")
      a.attach(id, "memo.aac", "son")
      val versions =
        a.db
          .noteVersionDao()
          .observe(id)
          .first()
          .map { it.body }
      for (password in listOf(null, "mot de passe")) {
        val file = File(context.cacheDir, "sauvegarde-test")
        a.backup.export(Uri.fromFile(file), "Sans titre", password)
        val fresh = device("fresh-$password")
        fresh.backup.import(Uri.fromFile(file), password)
        // twice: nothing is doubled
        fresh.backup.import(Uri.fromFile(file), password)
        assertEquals("Pain, lait", fresh.visible().single().body)
        assertEquals(folder, fresh.note(id)?.folderId)
        assertEquals(mapOf("memo.aac" to "son"), fresh.attached(id))
        assertEquals(
          1,
          fresh.db
            .attachmentDao()
            .getAll()
            .size,
        )
        assertEquals(
          versions,
          fresh.db
            .noteVersionDao()
            .observe(id)
            .first()
            .map { it.body },
        )
        file.delete()
      }
    }

  @Test
  fun aFileBroughtBackByABackupStays() =
    runBlocking {
      val id = a.write("Courses", "Pain")
      val file = a.attach(id, "memo.aac", "son")
      syncAll()
      val saved = File(context.cacheDir, "sauvegarde-test")
      a.backup.export(Uri.fromFile(saved), "Sans titre", null)
      a.attachments.remove(file)
      syncAll()
      assertTrue(b.attached(id).isEmpty())
      a.backup.import(Uri.fromFile(saved), null)
      syncAll()
      for (phone in listOf(a, b)) assertEquals(mapOf("memo.aac" to "son"), phone.attached(id))
      saved.delete()
      Unit
    }

  // --- the network lost at any moment

  @Test
  fun losingTheNetworkAtAnyRequestLosesNothing() =
    runBlocking {
      for (afterwards in listOf(false, true)) {
        var request = 1
        while (true) {
          val store = FakeDrive("coupure$request$afterwards@example.com")
          val one = device("one-$request-$afterwards")
          val two = device("two-$request-$afterwards")
          one.vault.create()
          val folder = one.notes.createFolder("Travail", null)
          val kept = one.write("Courses", "un\ndeux\ntrois", folder)
          val purged = one.write("Vieux", "à jeter")
          val locked = one.write("Secret", "caché")
          one.notes.setLocked(locked, true)
          one.attach(kept, "memo.m4a", "son")
          one.attach(purged, "vieux.m4a", "vieux son")
          one.sync(store)
          two.sync(store)
          two.vault.unlock(requireNotNull(one.vault.recoveryCode()))
          two.sync(store)
          two.edit(kept, "un\ndeux\nTROIS")
          two.sync(store)

          // everything at once on the first phone, then the network goes during its sync
          one.edit(kept, "UN\ndeux\ntrois")
          one.edit(locked, "mieux caché")
          val fresh = one.write("Neuve", "toute neuve")
          one.attach(fresh, "neuf.m4a", "neuf son")
          one.notes.deleteNote(purged)
          one.notes.purgeNote(purged)
          store.requests = 0
          store.failAt = request
          store.failAfterwards = afterwards
          val finished =
            try {
              one.sync(store)
              true
            } catch (error: DriveException) {
              throw error
            } catch (error: IOException) {
              false
            }
          store.failAt = 0
          repeat(4) {
            one.sync(store)
            two.sync(store)
          }
          val step = "request $request, afterwards $afterwards"
          for (phone in listOf(one, two)) {
            assertEquals(step, setOf("UN\ndeux\nTROIS", "mieux caché", "toute neuve"), phone.visible().map { it.body }.toSet())
            assertEquals(step, 3, phone.visible().size)
            assertEquals(step, mapOf("memo.m4a" to "son"), phone.attached(kept))
            assertEquals(step, mapOf("neuf.m4a" to "neuf son"), phone.attached(fresh))
          }
          assertEquals(step, 3, store.kinds()["note"])
          assertEquals(step, 2, store.kinds()["attachment"])
          one.close()
          two.close()
          devices -= one
          devices -= two
          if (finished) break
          request++
        }
        assertTrue("$request requests", request > 8)
      }
    }

  // --- anything, in any order

  @Test
  fun anyOrderOfEventsEndsTheSameEverywhereWithNothingLost() =
    runBlocking {
      repeat(SEEDS) { seed -> randomLife(seed, FakeDrive("vie$seed@example.com")) }
    }

  @Test
  fun anyOrderOfEventsThroughAWebDavServerEndsTheSameEverywhereWithNothingLost() =
    runBlocking {
      repeat(SEEDS) { seed -> randomLife(seed, MiniWebDav()) }
    }

  /**
   * Three phones, dozens of random actions, syncs lost midway. Every note carries a unique word
   * per writing: at the end all phones hold the same notes, and a word can only be missing if a
   * phone that had seen it rewrote or deleted it.
   */
  private suspend fun randomLife(
    seed: Int,
    cloud: Cloud,
  ) {
    val random = Random(seed)
    val phones = List(3) { device("life-$seed-$it", drift = listOf(0L, -7_200_000L, 3_600_000L)[it]) }
    val first = phones.first()
    val history = mutableListOf<String>()
    // a word last written on a phone and not replaced since by someone who had read it
    val alive = mutableSetOf<String>()
    val joined = mutableMapOf<String, String>()
    var words = 0

    fun wordsOf(text: String) = Regex("mot\\d+x").findAll(text).map { it.value }.toSet()

    suspend fun act() {
      val phone = phones.random(random)
      val note = phone.visible().randomOrNull(random)
      when (random.nextInt(20)) {
        0, 1 -> {
          val word = "mot${words++}x"
          alive += word
          history += "${phone.name} writes $word"
          phone.write(
            "Note $word",
            "$word\nligne\nfin",
            phone.db
              .folderDao()
              .getAll()
              .filter { it.deletedAt == null }
              .randomOrNull(random)
              ?.id,
          )
        }

        2, 3, 4 -> {
          note ?: return
          val word = "mot${words++}x"
          val lines = note.body.split('\n').toMutableList()
          val at = random.nextInt(lines.size)
          alive -= wordsOf(lines[at])
          alive += word
          lines[at] = word
          history += "${phone.name} edits ${note.title} with $word"
          phone.edit(note.id, lines.joinToString("\n"))
        }

        5 -> {
          note ?: return
          alive -= wordsOf(note.body)
          history += "${phone.name} trashes ${note.title}"
          phone.notes.deleteNote(note.id)
        }

        6 -> {
          val old = phone.all().filter { it.deletedAt != null }.randomOrNull(random) ?: return
          alive -= wordsOf(old.body)
          history += "${phone.name} purges ${old.title}"
          // its files on this phone go with it, even if someone else keeps the note
          joined -= phone.attached(old.id).keys
          phone.notes.purgeNote(old.id)
        }

        7 -> {
          val old = phone.all().filter { it.deletedAt != null }.randomOrNull(random) ?: return
          history += "${phone.name} restores ${old.title}"
          phone.notes.restoreNote(old.id)
        }

        8 -> {
          note?.let { phone.notes.setPinned(it.id, it.pinned.not()) }
        }

        9 -> {
          phone.notes.createFolder("Dossier ${words++}", null)
        }

        11 -> {
          note ?: return
          history += "${phone.name} locks or unlocks ${note.title}"
          phone.notes.setLocked(note.id, note.locked.not())
        }

        12 -> {
          val folder =
            phone.db
              .folderDao()
              .getAll()
              .filter { it.deletedAt == null }
              .randomOrNull(random)
          note?.let { phone.notes.moveNote(it.id, folder?.id) }
        }

        13 -> {
          val folder =
            phone.db
              .folderDao()
              .getAll()
              .filter { it.deletedAt == null }
              .randomOrNull(random) ?: return
          history += "${phone.name} trashes ${folder.name}"
          phone.visible().filter { it.folderId == folder.id }.forEach { alive -= wordsOf(it.body) }
          phone.notes.deleteFolder(folder.id)
        }

        14 -> {
          val folder =
            phone.db
              .folderDao()
              .getAll()
              .filter { it.deletedAt != null }
              .randomOrNull(random) ?: return
          history += "${phone.name} purges ${folder.name}"
          phone.all().filter { it.folderId == folder.id && it.deletedAt != null }.forEach { joined -= phone.attached(it.id).keys }
          phone.notes.purgeFolder(folder.id)
        }

        15 -> {
          val file =
            phone.db
              .attachmentDao()
              .getAll()
              .filter { it.deletedAt == null }
              .randomOrNull(random) ?: return
          joined -= file.name
          history += "${phone.name} removes ${file.name}"
          phone.attachments.remove(file.id)
        }

        10 -> {
          note ?: return
          val file = "fichier${words++}"
          joined[file] = note.id
          history += "${phone.name} attaches $file to ${note.title}"
          phone.attach(note.id, file, "contenu")
        }

        else -> {
          cloud.requests = 0
          cloud.failAt = if (random.nextInt(3) == 0) 1 + random.nextInt(25) else 0
          cloud.failAfterwards = random.nextBoolean()
          history += "${phone.name} syncs, network lost at ${cloud.failAt}"
          try {
            phone.sync(cloud.store(), full = random.nextInt(3) > 0)
          } catch (error: DriveException) {
            throw error
          } catch (error: IOException) {
            Unit
          }
          cloud.failAt = 0
        }
      }
    }

    first.vault.create()
    first.sync(cloud.store())
    phones.drop(1).forEach {
      it.sync(cloud.store())
      assertTrue(it.vault.unlock(requireNotNull(first.vault.recoveryCode())))
    }
    // some phones already write the new Drive format, others not yet
    phones.forEach { it.prefs.writeFormat2 = random.nextBoolean() }

    repeat(ACTIONS) { act() }
    // with Drive erased, a replaced word may also be found in the versions of its note
    val wiped = seed % 5 == 0
    if (wiped) {
      history += "Drive folder erased"
      cloud.wipe()
    }
    repeat(6) { phones.forEach { it.sync(cloud.store()) } }

    val story = "seed $seed\n" + history.joinToString("\n")

    // of a note in the trash, only the text matters
    suspend fun contentOf(phone: FakeDevice) =
      phone
        .all()
        .map {
          if (it.deletedAt ==
            null
          ) {
            listOf(it.id, it.title, it.body, it.pinned, it.locked, it.folderId, it.updatedAt)
          } else {
            listOf(it.id, it.title, it.body)
          }
        }.sortedBy { it.first().toString() }
        .joinToString("\n") { it.toString().replace("\n", "/") }
    for (phone in phones) {
      assertEquals(story, contentOf(first), contentOf(phone))
      assertEquals(story, emptyList<String>(), phone.all().filter { it.dirty }.map { it.id })
      val held =
        phone.all().flatMap { wordsOf(it.body) }.toSet() +
          phones
            .flatMap { p ->
              p.all().flatMap {
                p.db
                  .noteVersionDao()
                  .observe(it.id)
                  .first()
              }
            }.flatMap { if (wiped) wordsOf(it.body) else emptySet() }
      assertEquals(story, emptySet<String>(), alive - held)
      for (note in phone.all()) assertEquals(story, first.attached(note.id), phone.attached(note.id))
    }
    for ((file, noteId) in joined) {
      if (first.note(noteId) != null) assertTrue("$story\n$file is missing", file in first.attached(noteId))
    }
    // nothing left to do: a last sync sends and erases nothing
    val before = cloud.fileNames()
    phones.forEach { it.sync(cloud.store()) }
    assertEquals(story, before, cloud.fileNames())
    phones.forEach {
      it.close()
      devices -= it
    }
  }

  private companion object {
    const val SEEDS = 25
    const val ACTIONS = 80
  }
}
