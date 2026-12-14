package fr.tzimmer.indexnotes

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.MIGRATION_1_2
import fr.tzimmer.indexnotes.data.local.MIGRATION_2_3
import fr.tzimmer.indexnotes.data.local.MIGRATION_3_4
import fr.tzimmer.indexnotes.data.local.MIGRATION_4_5
import fr.tzimmer.indexnotes.data.local.MIGRATION_5_6
import fr.tzimmer.indexnotes.data.local.MIGRATION_6_7
import fr.tzimmer.indexnotes.data.local.MIGRATION_7_8
import fr.tzimmer.indexnotes.data.local.exactSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Une base créée par la toute première version d'IndexNotes s'ouvre avec la version actuelle,
 * sans rien perdre : Room applique les migrations puis vérifie que le schéma obtenu est bien
 * celui qu'il attend (sinon l'app planterait au démarrage chez ceux qui mettent à jour).
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val name = "migration-test.db"

  @Before
  fun clean() {
    context.deleteDatabase(name)
  }

  @After
  fun tearDown() {
    context.deleteDatabase(name)
  }

  @Test
  fun aVersion1DatabaseKeepsItsFoldersAndNotes() {
    // le schéma exact de la version 1, tel que Room l'avait créé
    context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `folders` (`id` TEXT NOT NULL, `parentId` TEXT, `name` TEXT NOT NULL, " +
          "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
          "`deletedAt` INTEGER, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_folders_parentId` ON `folders` (`parentId`)")
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `folderId` TEXT, `title` TEXT NOT NULL, " +
          "`body` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, " +
          "`deletedAt` INTEGER, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`folderId`) " +
          "REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
      )
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_folderId` ON `notes` (`folderId`)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updatedAt` ON `notes` (`updatedAt`)")
      db.execSQL("INSERT INTO folders VALUES ('f1', NULL, 'Travail', 1, 2, 0, NULL, 1)")
      db.execSQL("INSERT INTO notes VALUES ('n1', 'f1', 'Courses', 'Pain', 1, 2, 1, NULL, 1)")
      db.version = 1
    }

    val room =
      Room
        .databaseBuilder(context, IndexNotesDatabase::class.java, name)
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
        .setDriver(BundledSQLiteDriver())
        .build()

    runBlocking {
      val note = requireNotNull(room.noteDao().get("n1"))
      assertEquals("Courses", note.title)
      assertEquals("f1", note.folderId)
      assertFalse(note.locked)
      assertNull(note.syncedUpdatedAt)
      assertNull(note.reminderAt)
      assertEquals("Travail", requireNotNull(room.folderDao().get("f1")).name)
      // the search index is filled with the notes already there
      assertEquals(listOf("n1"), room.searchDao().hits(exactSearch("\"pain\"*")).map { it.noteId })
    }
    room.close()
  }
}
