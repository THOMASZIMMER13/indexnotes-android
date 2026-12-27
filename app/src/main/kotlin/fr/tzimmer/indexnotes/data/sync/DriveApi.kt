package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.random.Random

/** What Drive has of a file sent in pieces: its [fileId] once complete, else the number of bytes received. */
data class UploadProgress(
  val fileId: String?,
  val received: Long,
)

/** Une réponse d'erreur de Google Drive (401 : jeton expiré, 403 : accès refusé, 404…). */
class DriveException(
  val code: Int,
  message: String,
  service: String = "Google Drive",
) : IOException("$service $code: $message")

/**
 * L'API Google Drive v3, en REST, avec l'autorisation `drive.file` : l'app ne voit que les
 * fichiers qu'elle a créés, rangés dans un dossier « IndexNotes » de Drive. Chaque élément
 * est un fichier JSON, identifié par ses propriétés d'app (type, identifiant, date).
 */
class DriveApi(
  private val client: OkHttpClient,
  moshi: Moshi,
  private val baseUrl: String = "https://www.googleapis.com",
  private val firstPauseMs: Long = 1_000L,
  private val pause: suspend (Long) -> Unit = { delay(it) },
) {
  private val listAdapter = moshi.adapter(DriveFileList::class.java)
  private val fileAdapter = moshi.adapter(DriveFile::class.java)
  private val permissionsAdapter = moshi.adapter(DrivePermissionList::class.java)
  private val changesAdapter = moshi.adapter(DriveChangeList::class.java)
  private val startTokenAdapter = moshi.adapter(DriveStartPageToken::class.java)

  /**
   * A big file sent in pieces: the address where Drive receives them, valid for a week. If the
   * network goes, [uploadedSoFar] tells where to go on from.
   */
  suspend fun startUpload(
    token: String,
    parentId: String,
    name: String,
    properties: Map<String, String>,
    mime: String,
    size: Long,
  ): String =
    withContext(Dispatchers.IO) {
      val request =
        Request
          .Builder()
          .url(url("upload/drive/v3/files").addQueryParameter("uploadType", "resumable").fields("id").build())
          .header("X-Upload-Content-Type", mime)
          .header("X-Upload-Content-Length", size.toString())
          .post(metadataJson(name = name, parentId = parentId, properties = properties).toRequestBody(JSON))
      send(token, request) { response ->
        response.header("Location") ?: throw DriveException(response.code, "No upload address")
      }
    }

  /** Sends the piece of [file] that starts at [offset]; what Drive has then. */
  suspend fun sendPiece(
    token: String,
    address: String,
    file: File,
    offset: Long,
  ): UploadProgress =
    withContext(Dispatchers.IO) {
      val size = file.length()
      val length = minOf(PIECE_BYTES, size - offset)
      val body =
        object : RequestBody() {
          override fun contentType() = null

          override fun contentLength() = length

          override fun writeTo(sink: BufferedSink) {
            RandomAccessFile(file, "r").use { input ->
              input.seek(offset)
              val buffer = ByteArray(BUFFER)
              var left = length
              while (left > 0) {
                val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (read < 0) throw IOException("File shorter than expected")
                sink.write(buffer, 0, read)
                left -= read
              }
            }
          }
        }
      progress(
        token,
        Request
          .Builder()
          .url(address)
          .header("Content-Range", "bytes $offset-${offset + length - 1}/$size")
          .put(body),
      )
    }

  /** Where an interrupted upload stands. */
  suspend fun uploadedSoFar(
    token: String,
    address: String,
    size: Long,
  ): UploadProgress =
    withContext(Dispatchers.IO) {
      progress(
        token,
        Request
          .Builder()
          .url(address)
          .header("Content-Range", "bytes */$size")
          .put(ByteArray(0).toRequestBody()),
      )
    }

  private fun progress(
    token: String,
    request: Request.Builder,
  ): UploadProgress =
    client.newCall(request.header("Authorization", "Bearer $token").build()).execute().use { response ->
      when {
        response.isSuccessful -> {
          UploadProgress(requireNotNull(fileAdapter.fromJson(response.body.string())).id, 0)
        }

        // "308 Resume Incomplete": Range says what has arrived ("bytes=0-262143")
        response.code == HTTP_RESUME -> {
          UploadProgress(
            null,
            response
              .header("Range")
              ?.substringAfterLast('-')
              ?.toLongOrNull()
              ?.plus(1) ?: 0L,
          )
        }

        else -> {
          throw DriveException(response.code, response.body.string().take(200))
        }
      }
    }

  /** A new file of bytes (an attachment) in [parentId]; its id. */
  suspend fun createBytes(
    token: String,
    parentId: String,
    name: String,
    properties: Map<String, String>,
    bytes: ByteArray,
    mime: String,
  ): String {
    val metadata = metadataJson(name = name, parentId = parentId, properties = properties)
    val body =
      MultipartBody
        .Builder()
        .setType(RELATED)
        .addPart(metadata.toRequestBody(JSON))
        .addPart(bytes.toRequestBody(mime.toMediaTypeOrNull() ?: BYTES))
        .build()
    val request =
      Request
        .Builder()
        .url(url("upload/drive/v3/files").addQueryParameter("uploadType", "multipart").fields("id").build())
        .post(body)
    return requireNotNull(fileAdapter.fromJson(execute(token, request))).id
  }

  /** The bytes of a file. */
  suspend fun downloadBytes(
    token: String,
    fileId: String,
  ): ByteArray =
    withContext(Dispatchers.IO) {
      send(token, Request.Builder().url(url("drive/v3/files/$fileId").addQueryParameter("alt", "media").build()).get()) { response ->
        response.body.bytes()
      }
    }

  /** Where the list of changes starts now: changes after this moment come after this token. */
  suspend fun startPageToken(token: String): String =
    requireNotNull(startTokenAdapter.fromJson(get(token, url("drive/v3/changes/startPageToken").fields("startPageToken")))).startPageToken

  /** The changes of the files the app can see since [pageToken], and the token for next time. */
  suspend fun changes(
    token: String,
    pageToken: String,
  ): Pair<List<DriveChange>, String> {
    val all = mutableListOf<DriveChange>()
    var next: String? = pageToken
    var newStart: String? = null
    while (next != null) {
      val url =
        url("drive/v3/changes")
          .addQueryParameter("pageToken", next)
          .addQueryParameter("pageSize", "1000")
          .fields("nextPageToken,newStartPageToken,changes(fileId,removed,file(id,trashed,appProperties,sha256Checksum))")
      val page = requireNotNull(changesAdapter.fromJson(get(token, url)))
      all += page.changes
      next = page.nextPageToken
      newStart = page.newStartPageToken ?: newStart
    }
    return all to requireNotNull(newStart)
  }

  /**
   * The "IndexNotes" folders the app created at the Drive root, oldest first. There is only one,
   * unless two phones connected for the first time at the same moment.
   */
  suspend fun rootFolders(token: String): List<DriveFile> {
    val query = "name = '$ROOT_NAME' and mimeType = '$FOLDER_MIME' and 'root' in parents and trashed = false"
    val url =
      url("drive/v3/files")
        .addQueryParameter("q", query)
        .addQueryParameter("orderBy", "createdTime")
        .fields("files(id)")
    return listAdapter.fromJson(get(token, url))?.files.orEmpty()
  }

  /** The oldest "IndexNotes" folder at the Drive root, created if there is none yet. */
  suspend fun findOrCreateRootFolder(token: String): String {
    rootFolders(token).firstOrNull()?.let { return it.id }

    val metadata =
      """{"name":"$ROOT_NAME","mimeType":"$FOLDER_MIME","appProperties":{"$PROP_APP":"$APP_MARK","$PROP_KIND":"root"}}"""
    val created = execute(token, Request.Builder().url(url("drive/v3/files").fields("id").build()).post(metadata.toRequestBody(JSON)))
    val id = requireNotNull(fileAdapter.fromJson(created)).id
    // another phone may have created one at the same moment: everywhere, the oldest wins
    return rootFolders(token).firstOrNull()?.id ?: id
  }

  /** Moves the file [fileId] from the folder [from] to the folder [to]. */
  suspend fun move(
    token: String,
    fileId: String,
    from: String,
    to: String,
  ) {
    val url =
      url("drive/v3/files/$fileId")
        .addQueryParameter("addParents", to)
        .addQueryParameter("removeParents", from)
        .fields("id")
    execute(token, Request.Builder().url(url.build()).patch("{}".toRequestBody(JSON)))
  }

  /** Who can open the file [fileId]. */
  suspend fun permissions(
    token: String,
    fileId: String,
  ): List<DrivePermission> {
    val url = url("drive/v3/files/$fileId/permissions").fields("permissions(id,type,role,emailAddress,displayName)")
    return permissionsAdapter.fromJson(get(token, url))?.permissions.orEmpty()
  }

  /** Withdraws one person's access to the file [fileId]. */
  suspend fun removePermission(
    token: String,
    fileId: String,
    permissionId: String,
  ) {
    execute(token, Request.Builder().url(url("drive/v3/files/$fileId/permissions/$permissionId").build()).delete())
  }

  /** Tous les fichiers d'IndexNotes dans le dossier [parentId], page après page. */
  suspend fun listFiles(
    token: String,
    parentId: String,
  ): List<DriveFile> {
    val result = mutableListOf<DriveFile>()
    var pageToken: String? = null
    do {
      val url =
        url("drive/v3/files")
          .addQueryParameter("q", "'$parentId' in parents and trashed = false")
          .addQueryParameter("pageSize", "1000")
          .fields("nextPageToken,files(id,appProperties,sha256Checksum)")
      pageToken?.let { url.addQueryParameter("pageToken", it) }
      val page = requireNotNull(listAdapter.fromJson(get(token, url)))
      result += page.files.filter { it.appProperties?.get(PROP_APP) == APP_MARK }
      pageToken = page.nextPageToken
    } while (pageToken != null)
    return result
  }

  /** Le contenu JSON d'un fichier. */
  suspend fun download(
    token: String,
    fileId: String,
  ): String = get(token, url("drive/v3/files/$fileId").addQueryParameter("alt", "media"))

  /** Un nouveau fichier [name] dans [parentId] ; son identifiant. */
  suspend fun create(
    token: String,
    parentId: String,
    name: String,
    properties: Map<String, String>,
    json: String,
  ): String {
    val metadata = metadataJson(name = name, parentId = parentId, properties = properties)
    val request =
      Request
        .Builder()
        .url(url("upload/drive/v3/files").addQueryParameter("uploadType", "multipart").fields("id").build())
        .post(multipart(metadata, json))
    return requireNotNull(fileAdapter.fromJson(execute(token, request))).id
  }

  /** Remplace le contenu et les propriétés du fichier [fileId]. */
  suspend fun update(
    token: String,
    fileId: String,
    properties: Map<String, String>,
    json: String,
  ) {
    val metadata = metadataJson(name = null, parentId = null, properties = properties)
    val request =
      Request
        .Builder()
        .url(url("upload/drive/v3/files/$fileId").addQueryParameter("uploadType", "multipart").fields("id").build())
        .patch(multipart(metadata, json))
    execute(token, request)
  }

  /** Efface le fichier [fileId] ; déjà absent, ce n'est pas une erreur. */
  suspend fun delete(
    token: String,
    fileId: String,
  ) {
    try {
      execute(token, Request.Builder().url(url("drive/v3/files/$fileId").build()).delete())
    } catch (error: DriveException) {
      if (error.code != HTTP_NOT_FOUND) throw error
    }
  }

  /** A number that changes each time the file is written. */
  suspend fun version(
    token: String,
    fileId: String,
  ): String = get(token, url("drive/v3/files/$fileId").fields("version"))

  /** Lets [email] read and write the file; Google sends them a message. */
  suspend fun share(
    token: String,
    fileId: String,
    email: String,
    role: String = "writer",
  ) {
    val body = """{"type":"user","role":"$role","emailAddress":"${escape(email)}"}""".toRequestBody(JSON)
    execute(token, Request.Builder().url(url("drive/v3/files/$fileId/permissions").fields("id").build()).post(body))
  }

  /** The address of the Google account of this token. */
  suspend fun accountEmail(token: String): String? =
    EMAIL.find(get(token, url("drive/v3/about").fields("user(emailAddress)")))?.groupValues?.get(1)

  /** Whether this account can change the file (false for "lecture seule"). */
  suspend fun canEdit(
    token: String,
    fileId: String,
  ): Boolean = CAN_EDIT.containsMatchIn(get(token, url("drive/v3/files/$fileId").fields("capabilities(canEdit)")))

  private fun url(path: String): HttpUrl.Builder = "$baseUrl/$path".toHttpUrl().newBuilder()

  private fun HttpUrl.Builder.fields(value: String) = addQueryParameter("fields", value)

  private suspend fun get(
    token: String,
    url: HttpUrl.Builder,
  ): String = execute(token, Request.Builder().url(url.build()).get())

  private suspend fun execute(
    token: String,
    builder: Request.Builder,
  ): String =
    withContext(Dispatchers.IO) {
      send(token, builder) { it.body.string() }
    }

  /**
   * A request, tried again when Drive says it is busy or asks to slow down (429, 5xx, or 403
   * with a "rate limit" reason): after 1, 2 then 4 seconds, a little more so that several phones
   * do not all come back at once.
   */
  private suspend fun <T> send(
    token: String,
    builder: Request.Builder,
    read: (Response) -> T,
  ): T {
    val request = builder.header("Authorization", "Bearer $token").build()
    var attempt = 0
    while (true) {
      val (code, body) =
        client.newCall(request).execute().use { response ->
          if (response.isSuccessful) return read(response)
          response.code to response.body.string()
        }
      if (attempt == RETRIES || isBusy(code, body).not()) throw DriveException(code, body.take(200))
      pause((firstPauseMs shl attempt) + Random.nextLong(firstPauseMs / 2 + 1))
      attempt++
    }
  }

  private fun multipart(
    metadata: String,
    json: String,
  ): RequestBody =
    MultipartBody
      .Builder()
      .setType(RELATED)
      .addPart(metadata.toRequestBody(JSON))
      .addPart(json.toRequestBody(JSON))
      .build()

  private fun metadataJson(
    name: String?,
    parentId: String?,
    properties: Map<String, String>,
  ): String {
    val props = properties.entries.joinToString(",") { (key, value) -> "\"${escape(key)}\":\"${escape(value)}\"" }
    val parts =
      listOfNotNull(
        name?.let { "\"name\":\"${escape(it)}\"" },
        parentId?.let { "\"parents\":[\"${escape(it)}\"]" },
        "\"mimeType\":\"application/json\"",
        "\"appProperties\":{$props}",
      )
    return parts.joinToString(",", prefix = "{", postfix = "}")
  }

  private fun escape(value: String) = value.replace("\\", "\\\\").replace("\"", "\\\"")

  companion object {
    const val ROOT_NAME = "IndexNotes"
    const val FOLDER_MIME = "application/vnd.google-apps.folder"

    // les propriétés d'app de chaque fichier
    const val PROP_APP = "indexnotes"
    const val APP_MARK = "1"
    const val PROP_KIND = "kind"
    const val PROP_ID = "entityId"
    const val PROP_UPDATED = "updatedAt"
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_RESUME = 308
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_TOO_MANY = 429
    private const val RETRIES = 3
    private const val BUFFER = 64 * 1024

    // Drive wants multiples of 256 KB
    const val PIECE_BYTES = 1024L * 1024

    /** Busy or asking to slow down: the same request can work in a moment. */
    fun isBusy(
      code: Int,
      body: String,
    ): Boolean =
      code == HTTP_TOO_MANY || code in 500..599 || (code == HTTP_FORBIDDEN && body.contains("rateLimitExceeded", ignoreCase = true))

    private val JSON = "application/json; charset=UTF-8".toMediaType()
    private val RELATED = "multipart/related".toMediaType()
    private val BYTES = "application/octet-stream".toMediaType()
  }
}

private val EMAIL = Regex("\"emailAddress\"\\s*:\\s*\"([^\"]+)\"")
private val CAN_EDIT = Regex("\"canEdit\"\\s*:\\s*true")
