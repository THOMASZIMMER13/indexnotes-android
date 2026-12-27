package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.Moshi
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File

/** Le client Drive face à un faux serveur : requêtes envoyées et réponses lues. */
class DriveApiTest {
  private val server = MockWebServer()
  private lateinit var api: DriveApi
  private val pauses = mutableListOf<Long>()

  @BeforeEach
  fun setUp() {
    server.start()
    api = DriveApi(OkHttpClient(), Moshi.Builder().build(), server.url("").toString().trimEnd('/'), pause = { pauses += it })
  }

  @AfterEach
  fun tearDown() {
    runCatching { server.close() }
  }

  private fun json(body: String) =
    MockResponse
      .Builder()
      .code(200)
      .body(body)
      .addHeader("Content-Type", "application/json")
      .build()

  @Test
  fun `the file list is read page after page, keeping only IndexNotes files`() =
    runBlocking {
      server.enqueue(json("""{"files":[{"id":"a","appProperties":{"indexnotes":"1"}},{"id":"other"}],"nextPageToken":"p2"}"""))
      server.enqueue(json("""{"files":[{"id":"b","appProperties":{"indexnotes":"1"}}]}"""))

      val files = api.listFiles("token", "root")

      assertEquals(listOf("a", "b"), files.map { it.id })
      val first = server.takeRequest()
      assertEquals("Bearer token", first.headers["Authorization"])
      assertTrue(first.url.queryParameter("q")!!.contains("'root' in parents"))
      assertEquals("p2", server.takeRequest().url.queryParameter("pageToken"))
    }

  @Test
  fun `the root folder is found, or created when missing`() =
    runBlocking {
      server.enqueue(json("""{"files":[]}"""))
      server.enqueue(json("""{"id":"new-root"}"""))
      server.enqueue(json("""{"files":[{"id":"new-root"}]}"""))

      assertEquals("new-root", api.findOrCreateRootFolder("token"))
      server.takeRequest()
      val create = server.takeRequest()
      assertEquals("POST", create.method)
      assertTrue(create.body!!.utf8().contains("\"name\":\"IndexNotes\""))
    }

  @Test
  fun `the oldest root folder is adopted when two phones created one`() =
    runBlocking {
      server.enqueue(json("""{"files":[{"id":"oldest"},{"id":"newer"}]}"""))

      assertEquals("oldest", api.findOrCreateRootFolder("token"))
      assertEquals("createdTime", server.takeRequest().url.queryParameter("orderBy"))
    }

  @Test
  fun `a file is moved from one folder to the other`() =
    runBlocking {
      server.enqueue(json("""{"id":"f1"}"""))

      api.move("token", "f1", from = "dup", to = "kept")

      val request = server.takeRequest()
      assertEquals("PATCH", request.method)
      assertEquals("kept", request.url.queryParameter("addParents"))
      assertEquals("dup", request.url.queryParameter("removeParents"))
    }

  @Test
  fun `the people with access are read, and one of them removed`() =
    runBlocking {
      server.enqueue(json("""{"permissions":[{"id":"p1","role":"owner"},{"id":"p2","role":"writer","emailAddress":"a@b.c"}]}"""))
      server.enqueue(json("{}"))

      val people = api.permissions("token", "f1")
      api.removePermission("token", "f1", "p2")

      assertEquals(listOf("p1", "p2"), people.map { it.id })
      assertEquals("a@b.c", people[1].emailAddress)
      server.takeRequest()
      val delete = server.takeRequest()
      assertEquals("DELETE", delete.method)
      assertTrue(delete.url.encodedPath.endsWith("/files/f1/permissions/p2"))
    }

  @Test
  fun `a new file carries its name, folder and app properties, quotes escaped`() =
    runBlocking {
      server.enqueue(json("""{"id":"f1"}"""))

      val id = api.create("token", "root", "note-1.json", mapOf("kind" to "note", "entityId" to "1"), """{"title":"Dit \"bonjour\""}""")

      assertEquals("f1", id)
      val body = server.takeRequest().body!!.utf8()
      assertTrue(body.contains("\"parents\":[\"root\"]"))
      assertTrue(body.contains("\"appProperties\":{\"kind\":\"note\",\"entityId\":\"1\"}"))
      assertTrue(body.contains("Dit \\\"bonjour\\\""))
    }

  @Test
  fun `deleting a file already gone is not an error, a server error is`() =
    runBlocking {
      server.enqueue(MockResponse.Builder().code(404).build())
      api.delete("token", "gone")

      repeat(4) { server.enqueue(MockResponse.Builder().code(500).build()) }
      val error = assertThrows(DriveException::class.java) { runBlocking { api.delete("token", "f1") } }
      assertEquals(500, error.code)
    }

  private fun answer(
    code: Int,
    body: String = "",
    vararg headers: Pair<String, String>,
  ) = MockResponse
    .Builder()
    .code(code)
    .body(body)
    .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
    .build()

  @Test
  fun `when Drive is busy the request is tried again, later each time`() =
    runBlocking {
      server.enqueue(answer(503))
      server.enqueue(answer(429))
      server.enqueue(answer(403, """{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}"""))
      server.enqueue(answer(200, "bonjour"))

      assertEquals("bonjour", api.download("token", "a"))
      assertEquals(4, server.requestCount)
      assertTrue(pauses[0] in 1_000..1_500 && pauses[1] in 2_000..2_500 && pauses[2] in 4_000..4_500, pauses.toString())
    }

  @Test
  fun `a refusal is not tried again, and a busy Drive is given up after four times`() {
    server.enqueue(answer(403, "insufficientPermissions"))
    assertEquals(403, assertThrows(DriveException::class.java) { runBlocking { api.download("token", "a") } }.code)
    assertEquals(1, server.requestCount)

    repeat(4) { server.enqueue(answer(500)) }
    assertEquals(500, assertThrows(DriveException::class.java) { runBlocking { api.download("token", "a") } }.code)
    assertEquals(5, server.requestCount)
  }

  @Test
  fun `a big file goes in pieces and goes on where Drive stopped receiving`() =
    runBlocking {
      val file = File.createTempFile("piece", ".bin").apply { writeBytes(ByteArray(1_500_000) { (it % 251).toByte() }) }
      server.enqueue(answer(200, "", "Location" to server.url("/session").toString()))
      server.enqueue(answer(308, "", "Range" to "bytes=0-262143"))
      server.enqueue(answer(308, "", "Range" to "bytes=0-1310719"))
      server.enqueue(answer(200, """{"id":"new"}"""))
      server.enqueue(answer(308))

      val address = api.startUpload("token", "root", "a.bin", mapOf("k" to "v"), "audio/aac", file.length())
      var progress = api.sendPiece("token", address, file, 0)
      assertEquals(262_144, progress.received)
      progress = api.sendPiece("token", address, file, progress.received)
      assertEquals(1_310_720, progress.received)
      progress = api.sendPiece("token", address, file, progress.received)
      assertEquals("new", progress.fileId)
      assertEquals(0, api.uploadedSoFar("token", address, file.length()).received)

      assertEquals("resumable", server.takeRequest().url.queryParameter("uploadType"))
      assertEquals("bytes 0-1048575/1500000", server.takeRequest().headers["Content-Range"])
      assertEquals("bytes 262144-1310719/1500000", server.takeRequest().headers["Content-Range"])
      val last = server.takeRequest()
      assertEquals("bytes 1310720-1499999/1500000", last.headers["Content-Range"])
      assertEquals((1_310_720 % 251).toByte(), last.body!![0])
      assertEquals("bytes */1500000", server.takeRequest().headers["Content-Range"])
      file.delete()
      Unit
    }
}
