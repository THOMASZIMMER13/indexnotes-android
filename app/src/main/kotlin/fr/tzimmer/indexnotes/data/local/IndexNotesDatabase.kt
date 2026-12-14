package fr.tzimmer.indexnotes.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** The version of the database; a migration leads to it from each earlier one. */
const val DATABASE_VERSION = 8

/**
 * La base locale : la source de vérité de l'app, qui fonctionne entièrement hors ligne.
 * Google Drive n'en est qu'une copie synchronisée.
 */
@Database(
  entities = [FolderEntity::class, NoteEntity::class, NoteVersionEntity::class, SyncStateEntity::class, AttachmentEntity::class],
  version = DATABASE_VERSION,
  exportSchema = true,
)
abstract class IndexNotesDatabase : RoomDatabase() {
  abstract fun folderDao(): FolderDao

  abstract fun noteDao(): NoteDao

  abstract fun noteVersionDao(): NoteVersionDao

  abstract fun syncStateDao(): SyncStateDao

  abstract fun searchDao(): SearchDao

  abstract fun attachmentDao(): AttachmentDao
}

/** Version 2 : les notes verrouillées. Les notes existantes restent déverrouillées. */
val MIGRATION_1_2 =
  object : Migration(1, 2) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL("ALTER TABLE notes ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
    }
  }

/**
 * Version 3 : la version connue de Drive à la dernière synchronisation, pour reconnaître un vrai
 * conflit (modifié des deux côtés) sans dépendre de l'heure des téléphones. Vide au départ :
 * la première synchronisation la remplit.
 */
val MIGRATION_2_3 =
  object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL("ALTER TABLE notes ADD COLUMN syncedUpdatedAt INTEGER")
      connection.execSQL("ALTER TABLE folders ADD COLUMN syncedUpdatedAt INTEGER")
    }
  }

/** Version 4 : le rappel d'une note. Les notes existantes n'en ont pas. */
val MIGRATION_3_4 =
  object : Migration(3, 4) {
    override fun migrate(connection: SQLiteConnection) {
      connection.execSQL("ALTER TABLE notes ADD COLUMN reminderAt INTEGER")
    }
  }
