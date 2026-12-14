package fr.tzimmer.indexnotes.di

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.DATABASE_VERSION
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.MIGRATION_1_2
import fr.tzimmer.indexnotes.data.local.MIGRATION_2_3
import fr.tzimmer.indexnotes.data.local.MIGRATION_3_4
import fr.tzimmer.indexnotes.data.local.MIGRATION_4_5
import fr.tzimmer.indexnotes.data.local.MIGRATION_5_6
import fr.tzimmer.indexnotes.data.local.MIGRATION_6_7
import fr.tzimmer.indexnotes.data.local.MIGRATION_7_8
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteVersionDao
import fr.tzimmer.indexnotes.data.local.SEARCH_CALLBACK
import fr.tzimmer.indexnotes.data.local.SearchDao
import fr.tzimmer.indexnotes.data.local.SyncStateDao
import fr.tzimmer.indexnotes.data.local.VERSIONS_CALLBACK
import kotlinx.coroutines.Dispatchers
import java.io.File
import javax.inject.Singleton

/** La base Room et ses accès, partagés par toute l'app. */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
  @Provides
  @Singleton
  fun provideDatabase(
    @ApplicationContext context: Context,
  ): IndexNotesDatabase {
    copyBeforeMigration(context)
    return Room
      .databaseBuilder(context, IndexNotesDatabase::class.java, NAME)
      .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
      .addCallback(VERSIONS_CALLBACK)
      .addCallback(SEARCH_CALLBACK)
      .setDriver(BundledSQLiteDriver())
      .setQueryCoroutineContext(Dispatchers.IO)
      .build()
  }

  @Provides
  fun provideFolderDao(database: IndexNotesDatabase): FolderDao = database.folderDao()

  @Provides
  fun provideNoteDao(database: IndexNotesDatabase): NoteDao = database.noteDao()

  @Provides
  fun provideNoteVersionDao(database: IndexNotesDatabase): NoteVersionDao = database.noteVersionDao()

  @Provides
  fun provideSyncStateDao(database: IndexNotesDatabase): SyncStateDao = database.syncStateDao()

  @Provides
  fun provideSearchDao(database: IndexNotesDatabase): SearchDao = database.searchDao()

  @Provides
  fun provideAttachmentDao(database: IndexNotesDatabase): AttachmentDao = database.attachmentDao()

  /**
   * Before a migration, the database is copied as it was (files/indexnotes-before-v6.db…): if
   * anything went wrong, nothing is lost.
   */
  private fun copyBeforeMigration(context: Context) {
    val file = context.getDatabasePath(NAME)
    if (file.exists().not()) return
    val version =
      runCatching { SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version } }.getOrNull()
        ?: return
    if (version >= DATABASE_VERSION) return
    listOf("", "-wal", "-shm").forEach { suffix ->
      val source = File(file.path + suffix)
      if (source.exists()) source.copyTo(File(context.filesDir, "indexnotes-before-v$DATABASE_VERSION.db$suffix"), overwrite = true)
    }
  }

  private const val NAME = "indexnotes.db"
}
