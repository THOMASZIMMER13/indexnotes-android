package fr.tzimmer.indexnotes.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.crypto.BackupCrypto
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.repository.toFolder
import fr.tzimmer.indexnotes.data.repository.toNote
import fr.tzimmer.indexnotes.data.sync.FolderPayload
import fr.tzimmer.indexnotes.data.sync.NotePayload
import fr.tzimmer.indexnotes.data.sync.toEntity
import fr.tzimmer.indexnotes.data.sync.toPayload
import fr.tzimmer.indexnotes.domain.folderTree
import fr.tzimmer.indexnotes.domain.toMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** L'en-tête d'une sauvegarde : de quelle app, quel format, quand. */
@JsonClass(generateAdapter = true)
data class BackupManifest(
  val app: String = APP,
  val format: Int = FORMAT,
  val exportedAt: Long,
  val folders: Int,
  val notes: Int,
) {
  companion object {
    const val APP = "IndexNotes"
    const val FORMAT = 1
  }
}

/** An encrypted backup: [wrong] false when no password was given yet, true when it is wrong. */
class BackupPasswordException(
  val wrong: Boolean,
) : IOException(if (wrong) "Wrong password" else "Password needed")

/** Une sauvegarde illisible, ou qui ne vient pas d'IndexNotes. */
class BackupException(
  message: String,
) : IOException(message)

/**
 * La sauvegarde complète en ZIP, pour changer de téléphone sans Google Drive :
 * - `manifest.json`, `folders.json`, `notes.json` : tout, y compris « Supprimées récemment » ;
 * - `lisible/…` : chaque note en Markdown, rangée par dossier, pour la lire sans l'app.
 * La restauration fusionne avec ce qui est déjà là (voir [planImport]).
 */
@Singleton
class BackupManager
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val database: IndexNotesDatabase,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    moshi: Moshi,
  ) {
    private val manifestAdapter = moshi.adapter(BackupManifest::class.java)
    private val foldersAdapter =
      moshi.adapter<List<FolderPayload>>(Types.newParameterizedType(List::class.java, FolderPayload::class.java))
    private val notesAdapter =
      moshi.adapter<List<NotePayload>>(Types.newParameterizedType(List::class.java, NotePayload::class.java))

    /** Écrit la sauvegarde dans [uri] ; rend le nombre de notes sauvegardées. */
    suspend fun export(
      uri: Uri,
      untitled: String,
      password: String? = null,
    ): Int =
      withContext(Dispatchers.IO) {
        val folders = folderDao.getAll()
        val notes = noteDao.getAll()
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
          zip.write(
            MANIFEST,
            manifestAdapter.toJson(BackupManifest(exportedAt = System.currentTimeMillis(), folders = folders.size, notes = notes.size)),
          )
          zip.write(FOLDERS, foldersAdapter.toJson(folders.map { it.toPayload() }))
          zip.write(NOTES, notesAdapter.toJson(notes.map { it.toPayload() }))

          // la copie lisible : un fichier .md par note active, dans le chemin de ses dossiers
          val paths = readablePaths(folders.filter { it.deletedAt == null }.map { it.toFolder() })
          val used = mutableSetOf<String>()
          notes.filter { it.deletedAt == null }.forEach { note ->
            val domain = note.toNote()
            val dir = note.folderId?.let { paths[it] } ?: ""
            val base = safeName(domain.title.ifBlank { domain.body.lineSequence().firstOrNull { it.isNotBlank() } ?: untitled })
            var name = "$READABLE$dir$base.md"
            var index = 2
            while (!used.add(name)) name = "$READABLE$dir$base (${index++}).md"
            zip.write(name, toMarkdown(domain, untitled))
          }
        }
        // with a password, the whole ZIP is encrypted (Argon2id + AES-256-GCM)
        val bytes = if (password.isNullOrEmpty()) buffer.toByteArray() else BackupCrypto.seal(buffer.toByteArray(), password)
        val output = context.contentResolver.openOutputStream(uri) ?: throw BackupException("No output")
        output.use { it.write(bytes) }
        notes.size
      }

    /** Lit la sauvegarde [uri] et la fusionne avec le téléphone ; le bilan à annoncer. */
    suspend fun import(
      uri: Uri,
      password: String? = null,
    ): ImportPlan =
      withContext(Dispatchers.IO) {
        val raw =
          context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw BackupException("No input")
        val bytes =
          if (BackupCrypto.isEncrypted(raw)) {
            if (password.isNullOrEmpty()) throw BackupPasswordException(wrong = false)
            BackupCrypto.open(raw, password) ?: throw BackupPasswordException(wrong = true)
          } else {
            raw
          }
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
          generateSequence { zip.nextEntry }.forEach { entry ->
            if (entry.name in setOf(MANIFEST, FOLDERS, NOTES)) entries[entry.name] = zip.readBytes().decodeToString()
          }
        }
        val manifest =
          entries[MANIFEST]?.let { runCatching { manifestAdapter.fromJson(it) }.getOrNull() }
            ?: throw BackupException("Not an IndexNotes backup")
        if (manifest.app != BackupManifest.APP || manifest.format > BackupManifest.FORMAT) throw BackupException("Unsupported backup")

        val folders = entries[FOLDERS]?.let { foldersAdapter.fromJson(it) }.orEmpty().map { it.toEntity() }
        val notes = entries[NOTES]?.let { notesAdapter.fromJson(it) }.orEmpty().map { it.toEntity() }
        val plan = planImport(folderDao.getAll(), noteDao.getAll(), folders, notes)

        database.useWriterConnection { transactor ->
          transactor.immediateTransaction {
            plan.folders.forEach { folderDao.upsert(it) }
            plan.notes.forEach { noteDao.upsert(it) }
          }
        }
        plan
      }

    private fun ZipOutputStream.write(
      name: String,
      text: String,
    ) {
      putNextEntry(ZipEntry(name))
      write(text.toByteArray())
      closeEntry()
    }

    /** Le chemin lisible de chaque dossier (« Travail/Projets/ »). */
    private fun readablePaths(folders: List<fr.tzimmer.indexnotes.domain.Folder>): Map<String, String> {
      val byId = folders.associateBy { it.id }
      return folderTree(folders, emptyList()).associate { node ->
        val names = generateSequence(node.folder) { folder -> folder.parentId?.let { byId[it] } }.map { safeName(it.name) }.toList()
        node.folder.id to names.reversed().joinToString("/", postfix = "/")
      }
    }

    private fun safeName(name: String): String =
      name
        .replace(Regex("""[\\/:*?"<>|]"""), " ")
        .trim()
        .take(MAX_NAME)
        .ifEmpty { "_" }

    private companion object {
      const val MANIFEST = "manifest.json"
      const val FOLDERS = "folders.json"
      const val NOTES = "notes.json"
      const val READABLE = "lisible/"
      const val MAX_NAME = 60
    }
  }
