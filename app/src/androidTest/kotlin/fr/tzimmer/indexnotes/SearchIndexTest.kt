package fr.tzimmer.indexnotes

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.data.local.SEARCH_CALLBACK
import fr.tzimmer.indexnotes.data.local.exactSearch
import fr.tzimmer.indexnotes.data.local.trigramSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The search index follows the notes: written, changed, locked, put in the trash. */
@RunWith(AndroidJUnit4::class)
class SearchIndexTest {
  private lateinit var db: IndexNotesDatabase

  @Before
  fun open() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db =
      Room
        .inMemoryDatabaseBuilder(context, IndexNotesDatabase::class.java)
        .addCallback(SEARCH_CALLBACK)
        .setDriver(BundledSQLiteDriver())
        .build()
  }

  @After
  fun close() = db.close()

  private suspend fun found(expression: String) = db.searchDao().hits(exactSearch(expression)).map { it.noteId }

  @Test
  fun theIndexFollowsTheNotes() =
    runBlocking {
      val notes = db.noteDao()
      val note = NoteEntity("n1", null, "Courses", "Pain, épinards et beurre", 1, 1)
      notes.upsert(note)
      assertEquals(listOf("n1"), found("\"epinard\"*"))
      val snippet =
        db
          .searchDao()
          .hits(exactSearch("\"beurre\"*"))
          .single()
          .snippet
          .orEmpty()
      assertTrue(snippet, snippet.contains("beurre"))

      notes.upsert(note.copy(body = "Confiture", updatedAt = 2))
      assertEquals(emptyList<String>(), found("\"beurre\"*"))
      assertEquals(listOf("n1"), found("\"confiture\"*"))

      // a locked note is found by its title only
      notes.upsert(note.copy(body = "Confiture", locked = true, updatedAt = 3))
      assertEquals(emptyList<String>(), found("\"confiture\"*"))
      assertEquals(listOf("n1"), found("\"courses\"*"))

      // in the trash: no longer found
      notes.upsert(note.copy(deletedAt = 4, updatedAt = 4))
      assertEquals(emptyList<String>(), found("\"courses\"*"))
    }

  @Test
  fun trigramsFindAWordWithAMistake() =
    runBlocking {
      db.noteDao().upsert(NoteEntity("n1", null, "Courses", "", 1, 1))
      val hits = db.searchDao().hits(trigramSearch("\"cou\" OR \"our\" OR \"urc\"")).map { it.noteId }
      assertEquals(listOf("n1"), hits)
    }
}
