package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.RawQuery
import androidx.room.RoomDatabase
import androidx.room.RoomRawQuery
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** A note found by the search; [snippet]: the passage found, as TalkBack reads it. */
data class SearchHit(
  val noteId: String,
  val snippet: String?,
)

@Dao
interface SearchDao {
  @RawQuery
  suspend fun hits(query: RoomRawQuery): List<SearchHit>
}

/** The text indexed for a note: a locked note gives its title only, never its text. */
private const val BODY = "CASE WHEN new.locked THEN '' ELSE new.body END"

/**
 * The search index, kept by the database itself (SQLite FTS5, bundled with the app): `note_fts`
 * finds words and word starts without accents or case, `note_grams` (trigrams) finds them in
 * spite of a typing mistake. The rows follow the notes' rowid; notes in the trash are left out.
 */
private val SEARCH_SQL =
  listOf(
    "CREATE VIRTUAL TABLE IF NOT EXISTS note_fts USING fts5(noteId UNINDEXED, title, body, " +
      "tokenize = 'unicode61 remove_diacritics 2')",
    "CREATE VIRTUAL TABLE IF NOT EXISTS note_grams USING fts5(noteId UNINDEXED, text, tokenize = 'trigram')",
    """
    CREATE TRIGGER IF NOT EXISTS note_search_insert AFTER INSERT ON notes WHEN new.deletedAt IS NULL BEGIN
      DELETE FROM note_fts WHERE rowid = new.rowid;
      DELETE FROM note_grams WHERE rowid = new.rowid;
      INSERT INTO note_fts (rowid, noteId, title, body) VALUES (new.rowid, new.id, new.title, $BODY);
      INSERT INTO note_grams (rowid, noteId, text) VALUES (new.rowid, new.id, new.title || ' ' || $BODY);
    END
    """.trimIndent(),
    """
    CREATE TRIGGER IF NOT EXISTS note_search_update AFTER UPDATE OF title, body, locked, deletedAt ON notes BEGIN
      DELETE FROM note_fts WHERE rowid = old.rowid;
      DELETE FROM note_grams WHERE rowid = old.rowid;
      INSERT INTO note_fts (rowid, noteId, title, body) SELECT new.rowid, new.id, new.title, $BODY WHERE new.deletedAt IS NULL;
      INSERT INTO note_grams (rowid, noteId, text) SELECT new.rowid, new.id, new.title || ' ' || $BODY WHERE new.deletedAt IS NULL;
    END
    """.trimIndent(),
    """
    CREATE TRIGGER IF NOT EXISTS note_search_delete AFTER DELETE ON notes BEGIN
      DELETE FROM note_fts WHERE rowid = old.rowid;
      DELETE FROM note_grams WHERE rowid = old.rowid;
    END
    """.trimIndent(),
  )

/** For a new installation: Room creates its tables, the search index is added here. */
val SEARCH_CALLBACK =
  object : RoomDatabase.Callback() {
    override fun onCreate(connection: SQLiteConnection) {
      SEARCH_SQL.forEach { connection.execSQL(it) }
    }
  }

/** Version 7 : l'index de recherche, rempli avec les notes existantes. */
val MIGRATION_6_7 =
  object : Migration(6, 7) {
    override fun migrate(connection: SQLiteConnection) {
      SEARCH_SQL.forEach { connection.execSQL(it) }
      val body = "CASE WHEN locked THEN '' ELSE body END"
      connection.execSQL(
        "INSERT INTO note_fts (rowid, noteId, title, body) SELECT rowid, id, title, $body FROM notes WHERE deletedAt IS NULL",
      )
      connection.execSQL(
        "INSERT INTO note_grams (rowid, noteId, text) SELECT rowid, id, title || ' ' || $body FROM notes WHERE deletedAt IS NULL",
      )
    }
  }

/** The notes whose words match, best first, with the passage found. */
fun exactSearch(expression: String) =
  RoomRawQuery(
    "SELECT noteId, snippet(note_fts, 2, '', '', '…', 12) AS snippet FROM note_fts " +
      "WHERE note_fts MATCH ? ORDER BY rank LIMIT 500",
  ) { it.bindText(1, expression) }

/** The notes sharing letters with the words: candidates for the search with mistakes. */
fun trigramSearch(expression: String) =
  RoomRawQuery("SELECT noteId, NULL AS snippet FROM note_grams WHERE note_grams MATCH ? ORDER BY rank LIMIT 300") {
    it.bindText(1, expression)
  }
