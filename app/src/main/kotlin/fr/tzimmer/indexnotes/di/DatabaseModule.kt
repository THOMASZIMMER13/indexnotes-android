package fr.tzimmer.indexnotes.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.MIGRATION_1_2
import fr.tzimmer.indexnotes.data.local.MIGRATION_2_3
import fr.tzimmer.indexnotes.data.local.MIGRATION_3_4
import fr.tzimmer.indexnotes.data.local.NoteDao
import javax.inject.Singleton

/** La base Room et ses accès, partagés par toute l'app. */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
  @Provides
  @Singleton
  fun provideDatabase(
    @ApplicationContext context: Context,
  ): IndexNotesDatabase =
    Room
      .databaseBuilder(context, IndexNotesDatabase::class.java, "indexnotes.db")
      .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
      .build()

  @Provides
  fun provideFolderDao(database: IndexNotesDatabase): FolderDao = database.folderDao()

  @Provides
  fun provideNoteDao(database: IndexNotesDatabase): NoteDao = database.noteDao()
}
