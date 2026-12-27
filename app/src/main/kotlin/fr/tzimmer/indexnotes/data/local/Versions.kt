package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow

/**
 * An earlier version of a note: its title and text as they were at [savedAt] (when that version
 * was written). [capturedAt]: when it was kept. Only on this phone, never sent to Drive.
 */
@Entity(
  tableName = "note_versions",
  indices = [Index("noteId")],
  foreignKeys = [
    ForeignKey(entity = NoteEntity::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE),
  ],
)
data class NoteVersionEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val noteId: String,
  val title: String,
  val body: String,
  val savedAt: Long,
  val capturedAt: Long,
)

@Dao
interface NoteVersionDao {
  /** The versions of a note, the most recent first. */
  @Query("SELECT * FROM note_versions WHERE noteId = :noteId ORDER BY capturedAt DESC")
  fun observe(noteId: String): Flow<List<NoteVersionEntity>>

  @Query("SELECT * FROM note_versions")
  suspend fun getAll(): List<NoteVersionEntity>

  @Query("SELECT * FROM note_versions WHERE id = :id")
  suspend fun get(id: Long): NoteVersionEntity?

  /** Keeps a replaced text, whatever the moment of the last version; not twice the same. */
  @Query(
    "INSERT INTO note_versions (noteId, title, body, savedAt, capturedAt) " +
      "SELECT :noteId, :title, :body, :savedAt, :now WHERE NOT EXISTS " +
      "(SELECT 1 FROM note_versions WHERE noteId = :noteId AND title = :title AND body = :body)",
  )
  suspend fun keep(
    noteId: String,
    title: String,
    body: String,
    savedAt: Long,
    now: Long,
  )

  @Query("DELETE FROM note_versions WHERE noteId = :noteId")
  suspend fun deleteForNote(noteId: String)

  @Query("DELETE FROM note_versions WHERE capturedAt < :before")
  suspend fun deleteOlderThan(before: Long)
}

/** At most this many versions per note; older ones go away. */
const val VERSIONS_PER_NOTE = 20

/** A new version is kept at most once in this lapse: one per editing session, not per letter. */
const val VERSION_INTERVAL_MS = 10 * 60 * 1000L

private const val NOW_MS = "CAST(strftime('%s','now') AS INTEGER) * 1000"

/**
 * Kept by the database itself, whatever changes a note (editor, sync, restore): before its title
 * or text change, the previous content becomes a version, unless one was kept a moment ago.
 */
private val VERSION_TRIGGER =
  """
  CREATE TRIGGER IF NOT EXISTS note_version_on_edit AFTER UPDATE OF title, body ON notes
  WHEN (old.title != new.title OR old.body != new.body)
    AND (old.title != '' OR old.body != '')
    AND NOT EXISTS (
      SELECT 1 FROM note_versions WHERE noteId = old.id AND capturedAt > $NOW_MS - $VERSION_INTERVAL_MS
    )
  BEGIN
    INSERT INTO note_versions (noteId, title, body, savedAt, capturedAt)
      VALUES (old.id, old.title, old.body, old.updatedAt, $NOW_MS);
    DELETE FROM note_versions WHERE noteId = old.id AND id NOT IN (
      SELECT id FROM note_versions WHERE noteId = old.id ORDER BY capturedAt DESC LIMIT $VERSIONS_PER_NOTE
    );
  END
  """.trimIndent()

/** For a new installation: Room creates the table, the trigger is added here. */
val VERSIONS_CALLBACK =
  object : RoomDatabase.Callback() {
    override fun onCreate(connection: SQLiteConnection) {
      connection.execSQL(VERSION_TRIGGER)
    }
  }

/** Version 5 : l'historique des versions des notes. */
val MIGRATION_4_5 =
  object : Migration(4, 5) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `note_versions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
          "`noteId` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, " +
          "`capturedAt` INTEGER NOT NULL, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) " +
          "ON UPDATE NO ACTION ON DELETE CASCADE )",
      )
      connection.execSQL("CREATE INDEX IF NOT EXISTS `index_note_versions_noteId` ON `note_versions` (`noteId`)")
      connection.execSQL(VERSION_TRIGGER)
    }
  }
