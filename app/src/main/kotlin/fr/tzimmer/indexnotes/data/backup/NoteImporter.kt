package fr.tzimmer.indexnotes.data.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.ImportedNote
import fr.tzimmer.indexnotes.domain.htmlToNote
import fr.tzimmer.indexnotes.domain.keepChecklist
import fr.tzimmer.indexnotes.domain.markdownToNote
import fr.tzimmer.indexnotes.domain.pathParts
import fr.tzimmer.indexnotes.domain.withLabels
import fr.tzimmer.indexnotes.domain.withoutCommonRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** A note of a Google Takeout export of Keep (the JSON files of "Takeout/Keep"). */
@JsonClass(generateAdapter = true)
data class KeepNote(
  val title: String? = null,
  val textContent: String? = null,
  val listContent: List<KeepItem>? = null,
  val labels: List<KeepLabel>? = null,
  val isTrashed: Boolean = false,
  val isPinned: Boolean = false,
  val createdTimestampUsec: Long? = null,
  val userEditedTimestampUsec: Long? = null,
)

@JsonClass(generateAdapter = true)
data class KeepItem(
  val text: String = "",
  val isChecked: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class KeepLabel(
  val name: String,
)

/** What an import did: notes added, already present (left out), files that could not be read. */
data class ImportSummary(
  val imported: Int,
  val duplicates: Int,
  val unreadable: Int,
)

/**
 * Imports notes from other apps: Markdown or text files (Obsidian, Joplin, OneNote converted to
 * Markdown…), HTML pages (OneNote or browser exports), a Google Keep Takeout, or a ZIP holding
 * any of them with its folders. Everything goes into a new folder, nothing is overwritten.
 */
@Singleton
class NoteImporter
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val repository: NotesRepository,
    moshi: Moshi,
  ) {
    private val keepAdapter = moshi.adapter(KeepNote::class.java)

    suspend fun import(
      uris: List<Uri>,
      folderName: String,
    ): ImportSummary =
      withContext(Dispatchers.IO) {
        val files = mutableListOf<Pair<String, String>>()
        var unreadable = 0
        for (uri in uris) {
          val name = displayName(uri)
          try {
            val input = context.contentResolver.openInputStream(uri) ?: continue
            input.use { stream ->
              if (name.endsWith(".zip", ignoreCase = true)) {
                ZipInputStream(stream).use { zip ->
                  generateSequence { zip.nextEntry }.forEach { entry ->
                    val inside = entry.name
                    if (entry.isDirectory || inside.startsWith("__MACOSX") || readable(inside).not()) return@forEach
                    val bytes = zip.readAtMost(MAX_FILE_BYTES + 1)
                    if (bytes.size > MAX_FILE_BYTES) unreadable++ else files += inside to bytes.decodeToString()
                  }
                }
              } else if (readable(name)) {
                files += name to stream.readAtMost(MAX_FILE_BYTES).decodeToString()
              } else {
                unreadable++
              }
            }
          } catch (error: java.io.IOException) {
            unreadable++
          }
        }

        // Keep gives each note twice (.json and .html): the .json, more complete, is kept
        val jsonBases =
          files
            .map { it.first }
            .filter { it.endsWith(".json", true) }
            .map { it.substringBeforeLast('.') }
            .toSet()
        val kept = files.filterNot { (path, _) -> isHtml(path) && path.substringBeforeLast('.') in jsonBases }

        val keep = mutableListOf<ImportedNote>()
        val documents = mutableListOf<ImportedNote>()
        for ((path, content) in kept) {
          val note =
            when {
              path.endsWith(".json", true) -> keepNote(content)
              isHtml(path) -> htmlToNote(path, content)
              else -> markdownToNote(path, content)
            }
          when {
            note == null -> unreadable++
            note.title.isBlank() && note.body.isBlank() -> Unit
            path.endsWith(".json", true) -> keep += note
            else -> documents += note
          }
        }

        // the folders of the files, without the top folder they all share (the vault, the archive)
        val paths = withoutCommonRoot(documents.map { it.folderPath + "" })
        val placed = keep + documents.zip(paths) { note, path -> note.copy(folderPath = path.dropLast(1)) }
        val (imported, duplicates) = repository.importNotes(folderName, placed)
        ImportSummary(imported, duplicates, unreadable)
      }

    /** A Keep note, in a "Google Keep" folder; null for another JSON file or a note in the trash. */
    private fun keepNote(json: String): ImportedNote? {
      val keep =
        try {
          keepAdapter.fromJson(json)
        } catch (error: JsonDataException) {
          null
        } catch (error: JsonEncodingException) {
          null
        } ?: return null
      if (keep.textContent == null && keep.listContent == null) return null
      if (keep.isTrashed) return ImportedNote(emptyList(), "", "")
      val body = keep.listContent?.let { list -> keepChecklist(list.map { it.text to it.isChecked }) } ?: keep.textContent.orEmpty()
      return ImportedNote(
        folderPath = listOf(KEEP_FOLDER),
        title = keep.title.orEmpty(),
        body = withLabels(body, keep.labels.orEmpty().map { it.name }),
        createdAt = keep.createdTimestampUsec?.div(MICROS),
        updatedAt = keep.userEditedTimestampUsec?.div(MICROS),
        pinned = keep.isPinned,
      )
    }

    /** At most [limit] bytes of the stream (Java's readNBytes needs Android 13). */
    private fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
      val out = java.io.ByteArrayOutputStream()
      val buffer = ByteArray(BUFFER)
      while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
      }
      return out.toByteArray()
    }

    private fun displayName(uri: Uri): String =
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
      } ?: pathParts(uri.lastPathSegment.orEmpty()).lastOrNull().orEmpty()

    private fun readable(name: String) = EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }

    private fun isHtml(name: String) = name.endsWith(".html", true) || name.endsWith(".htm", true)

    private companion object {
      const val MAX_FILE_BYTES = 5 * 1024 * 1024
      const val MICROS = 1000L
      const val BUFFER = 8192
      const val KEEP_FOLDER = "Google Keep"
      val EXTENSIONS = listOf(".md", ".markdown", ".txt", ".json", ".html", ".htm")
    }
  }
