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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** A file too big to join to a note. */
class AttachmentTooLarge : IOException("Attachment too large")

/** The SHA-256 of some bytes, in hexadecimal. */
fun sha256Of(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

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
        val bytes = resolver.openInputStream(uri)?.use { readLimited(it) } ?: throw IOException("Unreadable file")
        save(noteId, name, mime, bytes)
      }

    /** A voice note just recorded in [recording]: moved into the note's files. */
    suspend fun addRecording(
      noteId: String,
      recording: File,
      name: String,
    ): AttachmentEntity =
      withContext(Dispatchers.IO) {
        val bytes = recording.readBytes()
        recording.delete()
        save(noteId, name, AUDIO_MIME, bytes)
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
      file(id).writeBytes(bytes)
      dao.upsert(AttachmentEntity(id, noteId, name, mime, bytes.size.toLong(), System.currentTimeMillis(), sha256Of(bytes), remoteId))
    }

    /** Removed from the note: the file goes now, Drive's copy at the next sync. */
    suspend fun remove(id: String) =
      withContext(Dispatchers.IO) {
        val attachment = dao.get(id) ?: return@withContext
        file(id).delete()
        if (attachment.remoteId == null) dao.delete(id) else dao.upsert(attachment.copy(deletedAt = System.currentTimeMillis()))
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

    /** A new empty file for a recording, in the cache until it is kept. */
    fun newRecordingFile(): File = File(context.cacheDir, "enregistrement-${UUID.randomUUID()}.m4a")

    private suspend fun save(
      noteId: String,
      name: String,
      mime: String,
      bytes: ByteArray,
    ): AttachmentEntity {
      val id = UUID.randomUUID().toString()
      file(id).writeBytes(bytes)
      val entity = AttachmentEntity(id, noteId, name.take(MAX_NAME), mime, bytes.size.toLong(), System.currentTimeMillis(), sha256Of(bytes))
      dao.upsert(entity)
      return entity
    }

    private fun readLimited(input: InputStream): ByteArray {
      val out = ByteArrayOutputStream()
      val buffer = ByteArray(BUFFER)
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
        if (out.size() > MAX_BYTES) throw AttachmentTooLarge()
      }
      return out.toByteArray()
    }

    companion object {
      const val AUDIO_MIME = "audio/mp4"
      const val MAX_BYTES = 25 * 1024 * 1024
      private const val DIR = "attachments"
      private const val AUTHORITY = ".files"
      private const val BUFFER = 64 * 1024
      private const val MAX_NAME = 120
    }
  }
