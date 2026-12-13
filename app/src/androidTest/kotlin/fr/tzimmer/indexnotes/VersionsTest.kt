package fr.tzimmer.indexnotes

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.sqlite.use
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.local.VERSIONS_CALLBACK
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The database keeps the earlier text of a note: once per editing session, never empty. */
@RunWith(AndroidJUnit4::class)
class VersionsTest {
  private lateinit var db: IndexNotesDatabase

  @Before
  fun open() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db =
      Room
        .inMemoryDatabaseBuilder(
          context,
          IndexNotesDatabase::class.java,
        ).addCallback(VERSIONS_CALLBACK)
        .setDriver(BundledSQLiteDriver())
        .build()
  }

  @After
  fun close() = db.close()

  @Test
  fun theTextBeforeAnEditingSessionIsKept() =
    runBlocking {
      val notes = db.noteDao()
      val note = NoteEntity("n1", null, "", "", 1, 1)
      notes.upsert(note)
      notes.upsert(note.copy(body = "Pain", updatedAt = 2))
      notes.upsert(note.copy(body = "Pain, lait", updatedAt = 3))
      notes.upsert(note.copy(body = "Pain, lait, oeufs", updatedAt = 4))

      val versions = db.noteVersionDao().observe("n1").first()
      // the empty start is not a version; the next edits fall in the same session
      assertEquals(listOf("Pain"), versions.map { it.body })
      assertEquals(2L, versions.single().savedAt)
    }

  /** The search of lot 1 needs FTS5 and its trigram tokenizer in the SQLite of the app. */
  @Test
  fun theBundledSqliteHasFts5AndTrigrams() {
    BundledSQLiteDriver().open(":memory:").use { connection ->
      connection.execSQL("CREATE VIRTUAL TABLE words USING fts5(text, tokenize = 'unicode61 remove_diacritics 2')")
      connection.execSQL("CREATE VIRTUAL TABLE grams USING fts5(text, tokenize = 'trigram')")
      connection.execSQL("INSERT INTO words VALUES ('Acheter du pain et des épinards')")
      connection.execSQL("INSERT INTO grams VALUES ('courses du samedi')")
      connection.prepare("SELECT count(*) FROM words WHERE words MATCH 'epinard*'").use {
        it.step()
        assertEquals(1L, it.getLong(0))
      }
      connection.prepare("SELECT count(*) FROM grams WHERE grams MATCH 'urse'").use {
        it.step()
        assertEquals(1L, it.getLong(0))
      }
    }
  }
}
