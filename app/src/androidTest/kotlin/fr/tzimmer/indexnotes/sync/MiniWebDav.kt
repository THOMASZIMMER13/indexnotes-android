package fr.tzimmer.indexnotes.sync

import fr.tzimmer.indexnotes.data.sync.SyncStore
import fr.tzimmer.indexnotes.data.sync.WebDavAccount
import fr.tzimmer.indexnotes.data.sync.WebDavName
import fr.tzimmer.indexnotes.data.sync.WebDavStore
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException

/** Where the phones of a test sync, whatever it is. */
interface Cloud {
  /** The number of the request (from 1) during which the network is lost; 0: never. */
  var failAt: Int

  /** The lost request was carried out all the same: only its answer is missing. */
  var failAfterwards: Boolean
  var requests: Int

  fun store(): SyncStore

  /** Everything is erased from outside the app. */
  fun wipe()

  fun fileNames(): List<String>

  fun texts(): List<String>
}

/**
 * A WebDAV server in memory, in place of the network: it answers the real requests of the app,
 * and can lose the network at a chosen one, before or after having carried it out.
 */
class MiniWebDav :
  Interceptor,
  Cloud {
  private val lock = Any()
  private val files = sortedMapOf<String, ByteArray>()
  private var folderExists = false
  private var writes = 0
  val account = WebDavAccount("https://nas.example/home/thomas", "thomas", "mot de passe é")
  private val client = OkHttpClient.Builder().addInterceptor(this).build()

  override var failAt = 0
  override var failAfterwards = false
  override var requests = 0

  override fun store(): SyncStore = WebDavStore(client, account)

  fun storeAs(other: WebDavAccount) = WebDavStore(client, other)

  override fun wipe() =
    synchronized(lock) {
      files.clear()
      folderExists = false
    }

  override fun fileNames() = synchronized(lock) { files.keys.toList() }

  override fun texts() = synchronized(lock) { files.values.map { String(it) } }

  fun kinds() = fileNames().mapNotNull { WebDavName.parse(it) }.groupingBy { it.id.substringBefore('~') }.eachCount()

  override fun intercept(chain: Interceptor.Chain): Response =
    synchronized(lock) {
      requests++
      val lost = requests == failAt
      if (lost && failAfterwards.not()) throw IOException("Network lost")
      val answer = answer(chain.request())
      if (lost) throw IOException("Network lost")
      answer
    }

  private fun answer(request: Request): Response {
    if (request.header("Authorization") != Credentials.basic(account.user, account.password, Charsets.UTF_8)) return reply(request, 401)
    val path = request.url.pathSegments.filter { it.isNotEmpty() }
    if (path.take(2) != listOf("home", "thomas")) return reply(request, 404)
    val name = path.getOrNull(3)
    val body = request.body?.let { Buffer().also(it::writeTo).readByteArray() } ?: ByteArray(0)
    if (request.method == "MKCOL") {
      if (folderExists) return reply(request, 405)
      folderExists = true
      return reply(request, 201)
    }
    if (folderExists.not()) return reply(request, 404)
    return when (request.method) {
      "PROPFIND" -> {
        when {
          name == null -> reply(request, 207, listing(files.keys))
          name in files -> reply(request, 207, listing(listOf(name)))
          else -> reply(request, 404)
        }
      }

      "PUT" -> {
        check(request.body!!.contentLength() == body.size.toLong())
        files[requireNotNull(name)] = body
        writes++
        reply(request, 201)
      }

      "GET" -> {
        files[name]?.let { reply(request, 200, it) } ?: reply(request, 404)
      }

      "DELETE" -> {
        if (files.remove(name) != null) reply(request, 204) else reply(request, 404)
      }

      "MOVE" -> {
        val content = files.remove(name) ?: return reply(request, 404)
        files[
          requireNotNull(request.header("Destination"))
            .toHttpUrl()
            .pathSegments
            .last(),
        ] = content
        reply(request, 201)
      }

      else -> {
        reply(request, 405)
      }
    }
  }

  private fun listing(names: Collection<String>): ByteArray {
    val entries =
      names.joinToString("") { name ->
        "<D:response><D:href>/home/thomas/IndexNotes/${name.replace("~", "%7E")}</D:href><D:propstat><D:prop><D:resourcetype/>" +
          "<D:getetag>\"${files[name].contentHashCode()}\"</D:getetag></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
      }
    val folder =
      "<D:response><D:href>/home/thomas/IndexNotes/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype>" +
        "</D:prop></D:propstat></D:response>"
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">$folder$entries</D:multistatus>".toByteArray()
  }

  private fun reply(
    request: Request,
    code: Int,
    body: ByteArray = ByteArray(0),
  ) = Response
    .Builder()
    .request(request)
    .protocol(Protocol.HTTP_1_1)
    .code(code)
    .message("answer")
    .body(body.toResponseBody())
    .build()
}
