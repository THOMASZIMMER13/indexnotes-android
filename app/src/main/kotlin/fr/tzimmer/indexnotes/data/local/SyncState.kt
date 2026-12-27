package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * What the last sync of an item left, per remote store ([provider]): its file there, the SHA-256
 * of what was sent or received (the integrity audit compares it), and the text at that moment
 * ([baseBody]: the common base of a three-way merge). No [remoteId]: a first upload that was
 * not confirmed yet.
 */
@Entity(tableName = "sync_state", primaryKeys = ["kind", "entityId", "provider"])
data class SyncStateEntity(
  val kind: String,
  val entityId: String,
  val provider: String,
  val remoteId: String?,
  val contentHash: String?,
  val baseBody: String?,
  val syncedAt: Long,
)

@Dao
interface SyncStateDao {
  @Upsert
  suspend fun upsert(state: SyncStateEntity)

  @Query("SELECT * FROM sync_state WHERE kind = :kind AND entityId = :entityId AND provider = :provider")
  suspend fun get(
    kind: String,
    entityId: String,
    provider: String,
  ): SyncStateEntity?

  @Query("DELETE FROM sync_state WHERE kind = :kind AND entityId = :entityId")
  suspend fun delete(
    kind: String,
    entityId: String,
  )

  /** Another Google account: nothing is known of its Drive. */
  @Query("DELETE FROM sync_state")
  suspend fun deleteAll()
}

/** Version 6 : l'état de synchronisation, séparé des notes, par lieu de stockage. */
val MIGRATION_5_6 =
  object : Migration(5, 6) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `sync_state` (`kind` TEXT NOT NULL, `entityId` TEXT NOT NULL, " +
          "`provider` TEXT NOT NULL, `remoteId` TEXT, `contentHash` TEXT, `baseBody` TEXT, " +
          "`syncedAt` INTEGER NOT NULL, PRIMARY KEY(`kind`, `entityId`, `provider`))",
      )
    }
  }
