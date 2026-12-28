package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.update.UpdateProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The file received can't be installed. */
internal class Refused(
  val problem: UpdateProblem,
) : Exception(problem.name)

/** Receives an APK from GitHub, one at a time. */
internal class ApkDownload(
  private val client: OkHttpClient,
) {
  @Volatile private var receiving: Call? = null

  private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "IndexNotes")

  private fun <T> call(
    request: Request,
    read: (Response) -> T,
  ): T {
    val call = client.newCall(request).also { receiving = it }
    return call.execute().use { response ->
      if (response.isSuccessful.not()) throw IOException("HTTP ${response.code}")
      read(response)
    }
  }

  /** The size of a file, without receiving it. */
  suspend fun sizeOf(url: String): Long =
    runInterruptible(Dispatchers.IO) {
      call(request(url).head().build()) { response ->
        response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("No size")
      }
    }

  /** Where an address leads after its redirections. */
  suspend fun destinationOf(url: String): String =
    runInterruptible(Dispatchers.IO) { call(request(url).head().build()) { it.request.url.toString() } }

  /** [url] into [target], of exactly [size] bytes, and with this [sha256] when it is known. */
  suspend fun receive(
    url: String,
    target: File,
    size: Long,
    sha256: String?,
    onPercent: (Int) -> Unit,
  ) = withContext(Dispatchers.IO) {
    val folder = requireNotNull(target.parentFile)
    folder.deleteRecursively()
    folder.mkdirs()
    // the file, then its copy given to Android
    if (folder.usableSpace < size * 2) throw Refused(UpdateProblem.NO_SPACE)
    val digest = MessageDigest.getInstance("SHA-256")
    var received = 0L
    call(request(url).build()) { response ->
      val input = response.body.byteStream()
      val buffer = ByteArray(BUFFER)
      target.outputStream().use { output ->
        while (true) {
          ensureActive()
          val read = input.read(buffer)
          if (read < 0) break
          received += read
          if (received > size) break
          digest.update(buffer, 0, read)
          output.write(buffer, 0, read)
          onPercent((received * 100 / size).toInt())
        }
      }
    }
    val found = digest.digest().joinToString("") { "%02x".format(it) }
    if (received != size || (sha256 != null && found != sha256)) throw Refused(UpdateProblem.DAMAGED)
  }

  /** A silent network would hold the download for a minute after it is cancelled. */
  fun stop() {
    receiving?.cancel()
  }

  private companion object {
    const val BUFFER = 64 * 1024
  }
}
