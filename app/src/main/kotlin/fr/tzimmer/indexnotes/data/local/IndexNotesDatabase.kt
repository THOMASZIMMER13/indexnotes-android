package fr.tzimmer.indexnotes.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * La base locale : la source de vérité de l'app, qui fonctionne entièrement hors ligne.
 * Google Drive n'en est qu'une copie synchronisée.
 */
@Database(
  entities = [FolderEntity::class, NoteEntity::class],
  version = 2,
  exportSchema = true,
)
abstract class IndexNotesDatabase : RoomDatabase() {
  abstract fun folderDao(): FolderDao

  abstract fun noteDao(): NoteDao
}

/** Version 2 : les notes verrouillées. Les notes existantes restent déverrouillées. */
val MIGRATION_1_2 =
  object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE notes ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
    }
  }
