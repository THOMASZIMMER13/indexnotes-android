package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow

/**
 * A file joined to a note (a photo, a document, a voice note), kept in the app's own storage.
 * [remoteId]: its file on Drive, null until sent; [deletedAt]: removed here, still to remove there.
 */
@Entity(tableName = "attachments", indices = [Index("noteId")])
data class AttachmentEntity(
  @PrimaryKey val id: String,
  val noteId: String,
  val name: String,
  val mime: String,
  val size: Long,
  val createdAt: Long,
  val sha256: String,
  val remoteId: String? = null,
  val deletedAt: Long? = null,
)

@Dao
interface AttachmentDao {
  @Query("SELECT * FROM attachments WHERE noteId = :noteId AND deletedAt IS NULL ORDER BY createdAt")
  fun observe(noteId: String): Flow<List<AttachmentEntity>>

  @Query("SELECT * FROM attachments WHERE noteId = :noteId")
  suspend fun getForNote(noteId: String): List<AttachmentEntity>

  @Query("SELECT * FROM attachments")
  suspend fun getAll(): List<AttachmentEntity>

  /** The files to send to Drive, or to remove from it. */
  @Query("SELECT count(*) FROM attachments WHERE remoteId IS NULL OR deletedAt IS NOT NULL")
  fun observePendingCount(): Flow<Int>

  @Query("SELECT * FROM attachments WHERE id = :id")
  suspend fun get(id: String): AttachmentEntity?

  @Upsert
  suspend fun upsert(attachment: AttachmentEntity)

  @Query("DELETE FROM attachments WHERE id = :id")
  suspend fun delete(id: String)
}

/** Version 8 : les pièces jointes et les notes vocales. */
val MIGRATION_7_8 =
  object : Migration(7, 8) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `attachments` (`id` TEXT NOT NULL, `noteId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
          "`mime` TEXT NOT NULL, `size` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `sha256` TEXT NOT NULL, " +
          "`remoteId` TEXT, `deletedAt` INTEGER, PRIMARY KEY(`id`))",
      )
      connection.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_noteId` ON `attachments` (`noteId`)")
    }
  }
