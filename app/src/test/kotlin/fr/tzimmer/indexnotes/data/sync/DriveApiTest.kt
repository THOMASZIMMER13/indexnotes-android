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

/** Le client Drive face à un faux serveur : requêtes envoyées et réponses lues. */
class DriveApiTest {
  private val server = MockWebServer()
  private lateinit var api: DriveApi

  @BeforeEach
  fun setUp() {
    server.start()
    api = DriveApi(OkHttpClient(), Moshi.Builder().build(), server.url("").toString().trimEnd('/'))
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

      server.enqueue(MockResponse.Builder().code(500).build())
      val error = assertThrows(DriveException::class.java) { runBlocking { api.delete("token", "f1") } }
      assertEquals(500, error.code)
    }
}
