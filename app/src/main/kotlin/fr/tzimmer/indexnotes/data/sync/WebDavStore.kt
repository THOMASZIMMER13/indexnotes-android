package fr.tzimmer.indexnotes.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

/** A WebDAV server and how to sign in: [url] is the folder that holds "IndexNotes". */
data class WebDavAccount(
  val url: String,
  val user: String,
  val password: String,
) {
  /** What tells this account from another one, without the password. */
  val id: String get() = "$user@${url.removePrefix("https://").trimEnd('/')}"
}

/** Another device replaced the file since it was listed: the sync starts over and sees both changes. */
class StoreChanged : IOException("Changed by another device")

/**
 * A WebDAV server (a Synology NAS, Nextcloud, pCloud…). It has no place for the properties of a
 * file, so its name carries them (see [WebDavName]): one request for the list tells everything
 * the sync needs. A file is written whole under a temporary name, then put in place: a lost
 * network never leaves a cut file.
 *
 * The id of a file is in its name, and stays the same when the file is rewritten. A file created
 * again has another one: the sync relies on it to see that the server was emptied and refilled.
 */
class WebDavStore(
  private val client: OkHttpClient,
  private val account: WebDavAccount,
) : SyncStore {
  override val name = "WebDAV"
  override val sharing = false

  private val base: HttpUrl =
    requireNotNull((account.url.trim().trimEnd('/') + "/").toHttpUrlOrNull()) { "Bad address" }
  private val folder: HttpUrl =
    base
      .newBuilder()
      .addPathSegment(FOLDER)
      .addPathSegment("")
      .build()

  // the files as last listed: id to its present name
  private var known = mapOf<String, Entry>()

  private class Entry(
    val name: String,
    val etag: String,
    val modified: String,
  )

  override suspend fun root(): String {
    try {
      entries()
    } catch (error: DriveException) {
      if (error.code != HTTP_NOT_FOUND) throw error
      // 405: another device has just created it
      call(request(folder).method("MKCOL", null), accepted = setOf(HTTP_NOT_ALLOWED)) { }
    }
    return FOLDER
  }

  /**
   * The files of the folder, each with what its name says; one file per item, the most recent.
   * Encryption keys are all kept: the sync picks the same one on every device.
   */
  override suspend fun list(folderId: String): List<RemoteFile> {
    val all = entries().mapNotNull { entry -> WebDavName.parse(entry.name)?.let { it to entry } }
    val kept = mutableMapOf<String, Pair<WebDavName, Entry>>()
    for (file in all) {
      val before = kept[file.first.item]
      if (before == null || file.first.isAfter(before.first)) kept[file.first.item] = file
    }
    // what an interrupted write left behind: the version it replaced
    all.filter { kept[it.first.item]?.second !== it.second }.forEach { remove(it.second.name) }
    known = kept.values.associate { (name, entry) -> name.id to entry }
    return kept.values.map { (name, _) -> RemoteFile(name.id, name.properties) }
  }

  private suspend fun entries(): List<Entry> {
    val body = PROPFIND.toRequestBody(XML)
    val answer = call(request(folder).header("Depth", "1").method("PROPFIND", body)) { it.body.string() }
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    val document =
      try {
        factory.newDocumentBuilder().parse(InputSource(StringReader(answer)))
      } catch (error: org.xml.sax.SAXException) {
        throw IOException("Not a WebDAV answer", error)
      }
    val responses = document.getElementsByTagNameNS(DAV, "response")
    return (0 until responses.length).mapNotNull { index ->
      val response = responses.item(index) as Element
      if (response.getElementsByTagNameNS(DAV, "collection").length > 0) return@mapNotNull null
      val href = response.text("href") ?: return@mapNotNull null
      val name = folder.resolve(href)?.pathSegments?.lastOrNull { it.isNotEmpty() } ?: return@mapNotNull null
      Entry(name, response.text("getetag").orEmpty(), response.text("getlastmodified").orEmpty())
    }
  }

  private fun Element.text(tag: String): String? =
    getElementsByTagNameNS(DAV, tag)
      .item(0)
      ?.textContent
      ?.trim()
      ?.ifEmpty { null }

  private suspend fun nameOf(fileId: String): String = (known[fileId] ?: list(FOLDER).let { known[fileId] })?.name ?: throw missing()

  override suspend fun read(fileId: String): String = String(raw(fileId))

  private suspend fun raw(fileId: String): ByteArray {
    val name = nameOf(fileId)
    return try {
      call(request(at(name)).get()) { it.body.bytes() }
    } catch (error: DriveException) {
      if (error.code == HTTP_NOT_FOUND) throw StoreChanged()
      throw error
    }
  }

  override suspend fun readBytes(fileId: String): ByteArray = raw(fileId).let { it.copyOfRange(headerEnd(it), it.size) }

  /** The name and type of a joined file do not fit in the name of its file here: its first line has them. */
  override suspend fun readJoined(file: RemoteFile): JoinedFile {
    val content = raw(file.id)
    val end = headerEnd(content)
    val header = JSONObject(String(content, 0, end))
    val properties = file.properties + header.keys().asSequence().associateWith { header.getString(it) }
    return JoinedFile(properties, content.copyOfRange(end, content.size))
  }

  private fun headerEnd(content: ByteArray): Int =
    (content.indexOf('\n'.code.toByte()) + 1).also {
      if (it ==
        0
      ) {
        throw IOException("Damaged file")
      }
    }

  override suspend fun create(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    content: String,
  ): String = put(properties, content.toByteArray().toRequestBody(JSON), replaces = null)

  override suspend fun createBytes(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    bytes: ByteArray,
    mime: String,
  ): String = put(properties, joined(properties, bytes.size.toLong()) { it.write(bytes) }, replaces = null)

  override suspend fun createFile(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    file: File,
    mime: String,
    key: String,
  ): String = put(properties, joined(properties, file.length()) { sink -> file.source().use { sink.writeAll(it) } }, replaces = null)

  private fun joined(
    properties: Map<String, String>,
    size: Long,
    content: (BufferedSink) -> Unit,
  ): RequestBody {
    val header = JSONObject(properties.filterKeys { it !in WebDavName.KEYS } as Map<*, *>).toString() + "\n"
    val start = header.toByteArray()
    return object : RequestBody() {
      override fun contentType(): MediaType = BYTES

      override fun contentLength() = start.size + size

      override fun writeTo(sink: BufferedSink) {
        sink.write(start)
        content(sink)
      }
    }
  }

  override suspend fun write(
    fileId: String,
    properties: Map<String, String>,
    content: String,
  ) {
    val before = nameOf(fileId)
    val kept = WebDavName.parse(before)?.properties.orEmpty()
    put(kept + properties, content.toByteArray().toRequestBody(JSON), replaces = before)
  }

  /** Sent whole under a temporary name, then renamed; the file it [replaces] goes last. */
  private suspend fun put(
    properties: Map<String, String>,
    body: RequestBody,
    replaces: String?,
  ): String {
    val target = WebDavName.of(if (replaces == null) properties + (WebDavName.CREATED to newMark()) else properties)
    val temporary = "$TEMPORARY${UUID.randomUUID()}"
    call(request(at(temporary)).put(body)) { }
    try {
      // every change gives a file another name: the one read before still being there means that
      // no other device changed it meanwhile
      if (replaces != null && exists(replaces).not()) throw StoreChanged()
      val move = request(at(temporary)).header("Destination", at(target.text).toString()).header("Overwrite", "T")
      call(move.method("MOVE", null)) { }
    } catch (error: IOException) {
      runCatching { remove(temporary) }
      throw error
    }
    known = known + (target.id to Entry(target.text, "", ""))
    if (replaces != null && replaces != target.text) remove(replaces)
    return target.id
  }

  private fun newMark() = UUID.randomUUID().toString().take(MARK_LENGTH)

  private suspend fun exists(name: String): Boolean =
    try {
      call(request(at(name)).header("Depth", "0").method("PROPFIND", PROPFIND.toRequestBody(XML))) { }
      true
    } catch (error: DriveException) {
      if (error.code != HTTP_NOT_FOUND) throw error
      false
    }

  override suspend fun delete(fileId: String) {
    val name = known[fileId]?.name ?: list(FOLDER).let { known[fileId]?.name } ?: return
    remove(name)
    known = known - fileId
  }

  private suspend fun remove(name: String) = call(request(at(name)).delete(), accepted = setOf(HTTP_NOT_FOUND)) { }

  override suspend fun version(fileId: String): String = nameOf(fileId)

  /** The state of the folder in one line: the names say every change. */
  override suspend fun startPageToken(): String =
    try {
      entries().map { it.name }.filter { WebDavName.parse(it) != null }.sorted().let { names ->
        MessageDigest.getInstance("SHA-256").digest(names.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }
      }
    } catch (error: DriveException) {
      if (error.code == HTTP_NOT_FOUND) EMPTY else throw error
    }

  override suspend fun changes(pageToken: String): Pair<List<DriveChange>, String> {
    val now = startPageToken()
    return (if (now == pageToken) emptyList() else listOf(DriveChange(removed = true))) to now
  }

  override suspend fun accountEmail(): String = account.id

  override suspend fun canEdit(fileId: String) = true

  /** Tries everything the sync does, with a file of its own: right address, password and permissions. */
  suspend fun check() {
    root()
    val name = "$TEMPORARY${UUID.randomUUID()}"
    call(request(at(name)).put("IndexNotes".toRequestBody(JSON))) { }
    try {
      val other = "$name-2"
      call(request(at(name)).header("Destination", at(other).toString()).header("Overwrite", "T").method("MOVE", null)) { }
      val read = call(request(at(other)).get()) { it.body.string() }
      remove(other)
      if (read != "IndexNotes") throw IOException("The server changed the file")
    } finally {
      runCatching { remove(name) }
    }
  }

  private fun at(name: String): HttpUrl =
    base
      .newBuilder()
      .addPathSegment(FOLDER)
      .addPathSegment(name)
      .build()

  private fun request(url: HttpUrl) =
    Request.Builder().url(url).header("Authorization", Credentials.basic(account.user, account.password, Charsets.UTF_8))

  private suspend fun <T> call(
    builder: Request.Builder,
    accepted: Set<Int> = emptySet(),
    read: (Response) -> T,
  ): T =
    withContext(Dispatchers.IO) {
      client.newCall(builder.build()).execute().use { response ->
        if (response.isSuccessful.not() && response.code !in accepted) {
          throw DriveException(response.code, response.message.ifEmpty { "HTTP" }, service = "WebDAV")
        }
        read(response)
      }
    }

  private fun missing() = DriveException(HTTP_NOT_FOUND, "File not found", service = "WebDAV")

  // sharing between people needs their Google accounts

  override suspend fun share(
    fileId: String,
    email: String,
    readOnly: Boolean,
  ): Unit = throw UnsupportedOperationException()

  override suspend fun permissions(fileId: String): List<DrivePermission> = emptyList()

  override suspend fun removePermission(
    fileId: String,
    permissionId: String,
  ): Unit = throw UnsupportedOperationException()

  private companion object {
    const val FOLDER = "IndexNotes"
    const val TEMPORARY = ".envoi-"
    const val EMPTY = "empty"
    const val MARK_LENGTH = 8
    const val DAV = "DAV:"
    const val HTTP_NOT_FOUND = 404
    const val HTTP_NOT_ALLOWED = 405
    val XML = "application/xml; charset=utf-8".toMediaType()
    val JSON = "application/json; charset=utf-8".toMediaType()
    val BYTES = "application/octet-stream".toMediaType()
    const val PROPFIND =
      "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
        "<propfind xmlns=\"DAV:\"><prop><resourcetype/><getetag/><getlastmodified/></prop></propfind>"
  }
}

/**
 * The name of a file on a WebDAV server: "note~<id>~<date>~f0~c<mark of its creation>.json". Short (a Synology encrypted
 * folder allows 143 characters) and without any character that Windows refuses.
 */
class WebDavName private constructor(
  val properties: Map<String, String>,
) {
  private val kind = properties[DriveApi.PROP_KIND].orEmpty()
  private val start = "$kind~${properties[DriveApi.PROP_ID].orEmpty().replace(':', '_')}"
  private val updatedAt = properties[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L

  /** Stays the same when the file is rewritten, not when it is created again. */
  val id: String = "$start~${properties[CREATED].orEmpty()}"

  /** What the file holds: there is one file for each, except for encryption keys. */
  val item: String = if (kind == VAULT) id else start

  val text: String
    get() {
      val extras = EXTRAS.mapNotNull { (letter, key) -> properties[key]?.let { "$letter$it" } }
      return (listOf(start, updatedAt.toString()) + extras).joinToString("~") + ".json"
    }

  fun isAfter(other: WebDavName) = updatedAt > other.updatedAt || (updatedAt == other.updatedAt && text > other.text)

  companion object {
    // the first letter of a part says what it is
    const val CREATED = "created"
    private const val VAULT = "vault"
    private val EXTRAS = listOf('n' to "noteId", 's' to "sealed", 'v' to "version", 'f' to "forked", 'c' to CREATED)

    /** The properties that a file name carries. */
    val KEYS = setOf(DriveApi.PROP_APP, DriveApi.PROP_KIND, DriveApi.PROP_ID, DriveApi.PROP_UPDATED) + EXTRAS.map { it.second }
    private const val PARTS = 3

    fun of(properties: Map<String, String>) = WebDavName(properties)

    /** Null for a file that is not from IndexNotes. */
    fun parse(name: String): WebDavName? {
      if (name.endsWith(".json").not() || name.startsWith(".")) return null
      val parts = name.removeSuffix(".json").split('~')
      if (parts.size < PARTS) return null
      val updatedAt = parts[2].toLongOrNull() ?: return null
      val properties =
        mutableMapOf(
          DriveApi.PROP_APP to DriveApi.APP_MARK,
          DriveApi.PROP_KIND to parts[0],
          DriveApi.PROP_ID to parts[1].replace('_', ':'),
          DriveApi.PROP_UPDATED to updatedAt.toString(),
        )
      for (part in parts.drop(PARTS)) {
        val key = EXTRAS.firstOrNull { it.first == part.firstOrNull() }?.second ?: continue
        properties[key] = part.substring(1)
      }
      return WebDavName(properties)
    }
  }
}
