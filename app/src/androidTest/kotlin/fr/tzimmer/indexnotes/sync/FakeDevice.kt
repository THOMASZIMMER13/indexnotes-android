package fr.tzimmer.indexnotes.sync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.squareup.moshi.Moshi
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.backup.BackupManager
import fr.tzimmer.indexnotes.data.crypto.DeviceKeys
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.crypto.SecretBox
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.local.SEARCH_CALLBACK
import fr.tzimmer.indexnotes.data.local.VERSIONS_CALLBACK
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.EnvelopeReader
import fr.tzimmer.indexnotes.data.sync.SharedFolders
import fr.tzimmer.indexnotes.data.sync.SyncEngine
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.data.sync.SyncStore
import fr.tzimmer.indexnotes.data.sync.SyncSummary
import fr.tzimmer.indexnotes.ui.common.Announcer
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.Base64

/** The time of the tests: each device's clock can run late or early. */
class TestClock {
  var now = 1_800_000_000_000L

  fun tick(ms: Long = 1_000L): Long {
    now += ms
    return now
  }
}

/** One phone with IndexNotes on it: the app's own code and database, in its own folder. */
class FakeDevice(
  base: Context,
  val name: String,
  private val time: TestClock,
  private val drift: Long = 0L,
) {
  private class OwnContext(
    private val base: Context,
    private val name: String,
  ) : ContextWrapper(base) {
    override fun getApplicationContext(): Context = this

    override fun getFilesDir() = File(base.filesDir, "device-$name").apply { mkdirs() }

    override fun getCacheDir() = File(base.cacheDir, "device-$name").apply { mkdirs() }

    override fun getSharedPreferences(
      file: String,
      mode: Int,
    ): SharedPreferences = base.getSharedPreferences("device-$name-$file", mode)
  }

  private object PlainBox : SecretBox {
    override fun seal(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    override fun open(sealed: String): ByteArray = Base64.getDecoder().decode(sealed)
  }

  private val context = OwnContext(base, name)

  init {
    context.filesDir.deleteRecursively()
    PREFERENCES.forEach {
      context
        .getSharedPreferences(it, Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit()
    }
  }

  val db =
    Room
      .inMemoryDatabaseBuilder(context, IndexNotesDatabase::class.java)
      .addCallback(VERSIONS_CALLBACK)
      .addCallback(SEARCH_CALLBACK)
      .setDriver(BundledSQLiteDriver())
      .build()
  private val moshi = Moshi.Builder().build()
  val prefs = SyncPreferences(context)
  val log = AppLog(context)
  val vault = NoteVault(context, PlainBox)
  val attachments = AttachmentStore(context, db.attachmentDao())
  val notes = NotesRepository(db.folderDao(), db.noteDao(), prefs, db.noteVersionDao(), db.searchDao(), attachments)
  val backup = BackupManager(context, db, db.folderDao(), db.noteDao(), db.attachmentDao(), db.noteVersionDao(), attachments, moshi)
  private val announcer = Announcer()
  private val envelopes = EnvelopeReader(moshi)
  val shared =
    SharedFolders(
      context,
      envelopes,
      db.folderDao(),
      db.noteDao(),
      prefs,
      log,
      notes,
      announcer,
      DeviceKeys(context, PlainBox),
      moshi,
    )
  val engine =
    SyncEngine(
      context,
      db.folderDao(),
      db.noteDao(),
      prefs,
      log,
      notes,
      announcer,
      shared,
      vault,
      envelopes,
      db.syncStateDao(),
      db.attachmentDao(),
      attachments,
      moshi,
    )

  init {
    notes.clock = { time.tick() + drift }
    engine.clock = { time.now + drift }
    attachments.clock = { time.tick() + drift }
  }

  suspend fun sync(
    drive: SyncStore,
    full: Boolean = true,
  ): SyncSummary = engine.run(drive, full)

  suspend fun write(
    title: String,
    body: String,
    folder: String? = null,
  ): String {
    val id = notes.createNote(folder)
    notes.updateNote(id, title, body)
    return id
  }

  suspend fun edit(
    id: String,
    body: String,
  ) = notes.updateNote(id, requireNotNull(note(id)).title, body)

  suspend fun note(id: String): NoteEntity? = db.noteDao().get(id)

  suspend fun all(): List<NoteEntity> = db.noteDao().getAll()

  suspend fun visible(): List<NoteEntity> = all().filter { it.deletedAt == null }

  suspend fun attach(
    noteId: String,
    fileName: String,
    content: String,
  ): String {
    val source = File(context.cacheDir, "source-$fileName").apply { writeText(content) }
    return attachments.addRecording(noteId, source, fileName).id
  }

  suspend fun attached(noteId: String): Map<String, String> =
    db
      .attachmentDao()
      .getForNote(noteId)
      .filter { it.deletedAt == null }
      .associate { it.name to attachments.file(it.id).readText() }

  suspend fun versionsOf(noteId: String): List<String> =
    db
      .noteVersionDao()
      .observe(noteId)
      .first()
      .map { it.body }

  fun journal() =
    log.entries.value
      .map { it.message }

  fun close() = db.close()

  private companion object {
    val PREFERENCES = listOf("drive_sync", "vault", "device_keys")
  }
}
