package fr.tzimmer.indexnotes.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.crypto.BackupCrypto
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.FolderDao
import fr.tzimmer.indexnotes.data.local.IndexNotesDatabase
import fr.tzimmer.indexnotes.data.local.NoteDao
import fr.tzimmer.indexnotes.data.local.NoteVersionDao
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
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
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

/** A file joined to a note, in the backup under "pieces-jointes/<id>". */
@JsonClass(generateAdapter = true)
data class BackupAttachment(
  val id: String,
  val noteId: String,
  val name: String,
  val mime: String,
  val sha256: String,
)

/** An earlier version of a note. */
@JsonClass(generateAdapter = true)
data class BackupVersion(
  val noteId: String,
  val title: String,
  val body: String,
  val savedAt: Long,
)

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
 * - `attachments.json`, `pieces-jointes/…` : les fichiers joints ; `versions.json` : l'historique ;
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
    private val attachmentDao: AttachmentDao,
    private val versionDao: NoteVersionDao,
    private val attachments: AttachmentStore,
    moshi: Moshi,
  ) {
    private val manifestAdapter = moshi.adapter(BackupManifest::class.java)
    private val foldersAdapter =
      moshi.adapter<List<FolderPayload>>(Types.newParameterizedType(List::class.java, FolderPayload::class.java))
    private val notesAdapter =
      moshi.adapter<List<NotePayload>>(Types.newParameterizedType(List::class.java, NotePayload::class.java))
    private val attachmentsAdapter =
      moshi.adapter<List<BackupAttachment>>(Types.newParameterizedType(List::class.java, BackupAttachment::class.java))
    private val versionsAdapter =
      moshi.adapter<List<BackupVersion>>(Types.newParameterizedType(List::class.java, BackupVersion::class.java))

    /**
     * Écrit la sauvegarde dans [uri] ; rend le nombre de notes sauvegardées. Préparée d'abord en
     * entier sur le téléphone : un échec ne laisse pas un fichier coupé parmi les sauvegardes.
     */
    suspend fun export(
      uri: Uri,
      untitled: String,
      password: String? = null,
    ): Int =
      withContext(Dispatchers.IO) {
        val prepared = File.createTempFile("sauvegarde", ".zip", context.cacheDir)
        try {
          val count = write(prepared, untitled)
          val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw BackupException("No output")
          output.buffered().use { target ->
            prepared.inputStream().use { source ->
              // with a password, the whole ZIP is encrypted (Argon2id + AES-256-GCM)
              if (password.isNullOrEmpty()) source.copyTo(target) else BackupCrypto.seal(source, target, password)
            }
          }
          count
        } finally {
          prepared.delete()
        }
      }

    private suspend fun write(
      target: File,
      untitled: String,
    ): Int {
      val folders = folderDao.getAll()
      val notes = noteDao.getAll()
      val files = attachmentDao.getAll().filter { it.deletedAt == null && attachments.file(it.id).exists() }
      ZipOutputStream(target.outputStream().buffered()).use { zip ->
        zip.write(
          MANIFEST,
          manifestAdapter.toJson(BackupManifest(exportedAt = System.currentTimeMillis(), folders = folders.size, notes = notes.size)),
        )
        zip.write(FOLDERS, foldersAdapter.toJson(folders.map { it.toPayload() }))
        zip.write(NOTES, notesAdapter.toJson(notes.map { it.toPayload() }))
        zip.write(ATTACHMENTS, attachmentsAdapter.toJson(files.map { BackupAttachment(it.id, it.noteId, it.name, it.mime, it.sha256) }))
        zip.write(VERSIONS, versionsAdapter.toJson(versionDao.getAll().map { BackupVersion(it.noteId, it.title, it.body, it.savedAt) }))

        // la copie lisible : un fichier .md par note active, dans le chemin de ses dossiers
        val paths = readablePaths(folders.filter { it.deletedAt == null }.map { it.toFolder() })
        val used = mutableSetOf<String>()

        fun unique(
          base: String,
          extension: String,
        ): String {
          var name = "$base$extension"
          var index = 2
          while (!used.add(name)) name = "$base (${index++})$extension"
          return name
        }
        val active = notes.filter { it.deletedAt == null }
        active.forEach { note ->
          val domain = note.toNote()
          val dir = note.folderId?.let { paths[it] } ?: ""
          val base = safeName(domain.title.ifBlank { domain.body.lineSequence().firstOrNull { it.isNotBlank() } ?: untitled })
          zip.write(unique("$READABLE$dir$base", ".md"), toMarkdown(domain, untitled))
        }
        files.forEach { file ->
          zip.putNextEntry(ZipEntry(FILES + file.id))
          attachments.file(file.id).inputStream().use { it.copyTo(zip) }
          zip.closeEntry()
        }
      }
      return notes.size
    }

    /** Lit la sauvegarde [uri] et la fusionne avec le téléphone ; le bilan à annoncer. */
    suspend fun import(
      uri: Uri,
      password: String? = null,
    ): ImportPlan =
      withContext(Dispatchers.IO) {
        val opened = File.createTempFile("restauration", ".zip", context.cacheDir)
        try {
          unpack(uri, password, opened)
          val zip =
            try {
              ZipFile(opened)
            } catch (error: ZipException) {
              throw BackupException("Not an IndexNotes backup")
            }
          zip.use { restore(it) }
        } finally {
          opened.delete()
        }
      }

    /** The ZIP of the backup [uri], decrypted if needed, in [target]. */
    private fun unpack(
      uri: Uri,
      password: String?,
      target: File,
    ) {
      val input = context.contentResolver.openInputStream(uri)?.buffered() ?: throw BackupException("No input")
      input.use { source ->
        source.mark(PEEK)
        val start = ByteArray(PEEK - 1)
        val read = source.read(start).coerceAtLeast(0)
        source.reset()
        target.outputStream().buffered().use { output ->
          if (BackupCrypto.isEncrypted(start.copyOf(read)).not()) {
            source.copyTo(output)
            return
          }
          if (password.isNullOrEmpty()) throw BackupPasswordException(wrong = false)
          if (BackupCrypto.open(source, output, password).not()) throw BackupPasswordException(wrong = true)
        }
      }
    }

    private suspend fun restore(zip: ZipFile): ImportPlan {
      fun text(name: String) = zip.getEntry(name)?.let { entry -> zip.getInputStream(entry).use { it.readBytes().decodeToString() } }
      val manifest =
        text(MANIFEST)?.let { runCatching { manifestAdapter.fromJson(it) }.getOrNull() }
          ?: throw BackupException("Not an IndexNotes backup")
      if (manifest.app != BackupManifest.APP || manifest.format > BackupManifest.FORMAT) throw BackupException("Unsupported backup")

      val folders = text(FOLDERS)?.let { foldersAdapter.fromJson(it) }.orEmpty().map { it.toEntity() }
      val notes = text(NOTES)?.let { notesAdapter.fromJson(it) }.orEmpty().map { it.toEntity() }
      val versions = text(VERSIONS)?.let { versionsAdapter.fromJson(it) }.orEmpty()
      val files = text(ATTACHMENTS)?.let { attachmentsAdapter.fromJson(it) }.orEmpty()
      val plan = planImport(folderDao.getAll(), noteDao.getAll(), folders, notes)

      database.useWriterConnection { transactor ->
        transactor.immediateTransaction {
          plan.folders.forEach { folderDao.upsert(it) }
          plan.notes.forEach { noteDao.upsert(it) }
        }
      }
      val present = noteDao.getAll().map { it.id }.toSet()
      versions.filter { it.noteId in present }.forEach { versionDao.keep(it.noteId, it.title, it.body, it.savedAt, it.savedAt) }
      for (file in files) {
        val entry = zip.getEntry(FILES + file.id) ?: continue
        if (file.noteId !in present || ID.matches(file.id).not()) continue
        // already joined to this note, under any id
        if (attachmentDao.getForNote(file.noteId).any { it.id == file.id || (it.deletedAt == null && it.sha256 == file.sha256) }) continue
        zip.getInputStream(entry).use { attachments.restore(file.id, file.noteId, file.name, file.mime, it) }
      }
      return plan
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
      const val ATTACHMENTS = "attachments.json"
      const val VERSIONS = "versions.json"
      const val FILES = "pieces-jointes/"
      const val READABLE = "lisible/"

      // enough of the start of a file to recognize an encrypted backup
      const val PEEK = 64
      val ID = Regex("[0-9a-fA-F-]{36}")
      const val MAX_NAME = 60
    }
  }
