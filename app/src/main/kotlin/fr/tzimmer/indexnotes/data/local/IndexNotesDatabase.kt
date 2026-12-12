package fr.tzimmer.indexnotes.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * La base locale : la source de vérité de l'app, qui fonctionne entièrement hors ligne.
 * Google Drive (lot 2) n'en est qu'une copie synchronisée.
 */
@Database(
  entities = [FolderEntity::class, NoteEntity::class],
  version = 1,
  exportSchema = true,
)
abstract class IndexNotesDatabase : RoomDatabase() {
  abstract fun folderDao(): FolderDao

  abstract fun noteDao(): NoteDao
}
