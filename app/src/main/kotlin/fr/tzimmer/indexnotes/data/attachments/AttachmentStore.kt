package fr.tzimmer.indexnotes.data.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.local.AttachmentDao
import fr.tzimmer.indexnotes.data.local.AttachmentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** A file too big to join to a note. */
class AttachmentTooLarge : IOException("Attachment too large")

/** The SHA-256 of a file, in hexadecimal. */
fun sha256Of(file: File): String {
  val digest = MessageDigest.getInstance("SHA-256")
  file.inputStream().use { input ->
    val buffer = ByteArray(DIGEST_BUFFER)
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      digest.update(buffer, 0, read)
    }
  }
  return digest.digest().joinToString("") { "%02x".format(it) }
}

private const val DIGEST_BUFFER = 64 * 1024

/**
 * The files joined to notes, in the app's private storage ("attachments/<id>"): out of the
 * gallery and of other apps, opened only when asked, through a temporary permission.
 */
@Singleton
class AttachmentStore
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val dao: AttachmentDao,
  ) {
    // a clock the tests can set
    internal var clock: () -> Long = System::currentTimeMillis

    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }

    fun observe(noteId: String) = dao.observe(noteId)

    fun file(id: String) = File(dir, id)

    /** Copies the file [uri] chosen by the user and joins it to the note. */
    suspend fun add(
      noteId: String,
      uri: Uri,
    ): AttachmentEntity =
      withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name =
          resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
          } ?: uri.lastPathSegment ?: "fichier"
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val id = UUID.randomUUID().toString()
        val target = file(id)
        try {
          resolver.openInputStream(uri)?.use { input -> copyLimited(input, target) } ?: throw IOException("Unreadable file")
          record(id, noteId, name, mime)
        } catch (error: Throwable) {
          target.delete()
          throw error
        }
      }

    /** A voice note just recorded in [recording]: moved into the note's files. */
    suspend fun addRecording(
      noteId: String,
      recording: File,
      name: String,
    ): AttachmentEntity =
      withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        // same storage: moved at once, never half copied
        if (recording.renameTo(file(id)).not()) {
          recording.copyTo(file(id), overwrite = true)
          recording.delete()
        }
        record(id, noteId, name, AUDIO_MIME)
      }

    /** A file of a backup, joined to its note again and sent to Drive as a new one. */
    suspend fun restore(
      id: String,
      noteId: String,
      name: String,
      mime: String,
      input: InputStream,
    ) = withContext(Dispatchers.IO) {
      val part = File(dir, "$id.part")
      part.outputStream().use { input.copyTo(it) }
      if (part.renameTo(file(id)).not()) throw IOException("Storage")
      record(id, noteId, name, mime)
    }

    /** A file received from Drive. */
    suspend fun receive(
      id: String,
      noteId: String,
      name: String,
      mime: String,
      bytes: ByteArray,
      remoteId: String,
    ) = withContext(Dispatchers.IO) {
      // whole or not at all: a phone turned off midway does not leave a cut file
      val part = File(dir, "$id.part")
      part.writeBytes(bytes)
      val target = file(id)
      if (part.renameTo(target).not()) throw IOException("Storage")
      dao.upsert(AttachmentEntity(id, noteId, name, mime, target.length(), clock(), sha256Of(target), remoteId))
    }

    /** Removed from the note: the file goes now, Drive's copy at the next sync. */
    suspend fun remove(id: String) =
      withContext(Dispatchers.IO) {
        val attachment = dao.get(id) ?: return@withContext
        file(id).delete()
        if (attachment.remoteId == null) dao.delete(id) else dao.upsert(attachment.copy(deletedAt = clock()))
      }

    /** The note is deleted for good: its files too, here and at the next sync on Drive. */
    suspend fun removeForNote(noteId: String) = dao.getForNote(noteId).forEach { remove(it.id) }

    /** The note was deleted for good on another device, which takes care of Drive. */
    suspend fun forgetForNote(noteId: String) = dao.getForNote(noteId).forEach { forget(it.id) }

    /** Removed on another device: gone here too. */
    suspend fun forget(id: String) =
      withContext(Dispatchers.IO) {
        file(id).delete()
        dao.delete(id)
      }

    /** An address other apps can open, for "Ouvrir". */
    fun shareUri(id: String): Uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY, file(id))

    /** The encrypted copy of a file, while it is being sent. */
    fun sealedCopy(id: String): File = File(File(context.cacheDir, "sealed").apply { mkdirs() }, id)

    /** The note has files of its own, or a recording on its way: it is not an empty note. */
    suspend fun isUsedBy(noteId: String): Boolean =
      dao.getForNote(noteId).any { it.deletedAt == null } || recordings().any { noteOfRecording(it) == noteId }

    private val recordingsDir: File get() = File(context.filesDir, RECORDINGS).apply { mkdirs() }

    /** A new file for a recording of the note [noteId]: kept through a restart, and its note known. */
    fun newRecordingFile(noteId: String): File = File(recordingsDir, "$noteId$SEPARATOR${UUID.randomUUID()}.aac")

    /** The recordings not joined to their note yet. */
    fun recordings(): List<File> = recordingsDir.listFiles().orEmpty().toList()

    private suspend fun record(
      id: String,
      noteId: String,
      name: String,
      mime: String,
    ): AttachmentEntity {
      val stored = file(id)
      val entity = AttachmentEntity(id, noteId, name.take(MAX_NAME), mime, stored.length(), clock(), sha256Of(stored))
      dao.upsert(entity)
      return entity
    }

    private fun copyLimited(
      input: InputStream,
      target: File,
    ) = target.outputStream().use { output ->
      val buffer = ByteArray(BUFFER)
      var total = 0L
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > MAX_BYTES) throw AttachmentTooLarge()
        output.write(buffer, 0, read)
      }
    }

    companion object {
      const val AUDIO_MIME = "audio/aac"
      const val MAX_BYTES = 25 * 1024 * 1024
      private const val DIR = "attachments"
      private const val RECORDINGS = "recordings"
      private const val SEPARATOR = "_"

      /** The note a recording file belongs to. */
      fun noteOfRecording(recording: File): String? = recording.name.substringBefore(SEPARATOR, "").ifEmpty { null }

      private const val AUTHORITY = ".files"
      private const val BUFFER = 64 * 1024
      private const val MAX_NAME = 120
    }
  }
