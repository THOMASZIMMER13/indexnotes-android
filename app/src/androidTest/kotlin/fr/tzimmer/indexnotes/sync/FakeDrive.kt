package fr.tzimmer.indexnotes.sync

import fr.tzimmer.indexnotes.data.sync.DriveApi
import fr.tzimmer.indexnotes.data.sync.DriveChange
import fr.tzimmer.indexnotes.data.sync.DriveException
import fr.tzimmer.indexnotes.data.sync.DriveFile
import fr.tzimmer.indexnotes.data.sync.DrivePermission
import fr.tzimmer.indexnotes.data.sync.RemoteFile
import fr.tzimmer.indexnotes.data.sync.SyncStore
import java.io.IOException
import java.security.MessageDigest

/**
 * A Google Drive in memory, for one account: files, their properties, the list of changes. It
 * can lose the network at a chosen request, before or after having done what was asked.
 */
class FakeDrive(
  private val account: String = "thomas@example.com",
) : SyncStore,
  Cloud {
  class Stored(
    val id: String,
    val name: String,
    val properties: Map<String, String>,
    val content: ByteArray,
    val version: Int,
  )

  val files = linkedMapOf<String, Stored>()
  private val changes = mutableListOf<String>()
  private var next = 0

  /** The number of the request (from 1) during which the network is lost; 0: never. */
  override var failAt = 0

  /** The lost request was carried out by Drive all the same: only its answer is missing. */
  override var failAfterwards = false
  override var requests = 0

  override fun store(): SyncStore = this

  override fun fileNames() = files.keys.toList()

  /** A file with this name is refused, as Drive does for a wrong request. */
  var refused: String? = null

  /** Called at each file read: what the user does while a sync is running. */
  var onRead: (suspend () -> Unit)? = null

  override val name = "Fake Drive"

  private inline fun <T> request(action: () -> T): T {
    requests++
    val lost = requests == failAt
    if (lost && failAfterwards.not()) throw IOException("Network lost")
    val result = action()
    if (lost) throw IOException("Network lost")
    return result
  }

  fun kinds() = files.values.groupingBy { it.properties[DriveApi.PROP_KIND] }.eachCount()

  override fun texts() = files.values.map { String(it.content) }

  /** The user erases the whole IndexNotes folder on drive.google.com. */
  override fun wipe() {
    changes += files.keys
    files.clear()
  }

  private fun file(id: String) = files[id] ?: throw DriveException(404, "File not found")

  private fun put(
    id: String,
    name: String,
    properties: Map<String, String>,
    content: ByteArray,
    version: Int,
  ) {
    files[id] = Stored(id, name, properties, content, version)
    changes += id
  }

  private fun sha(content: ByteArray) = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }

  override suspend fun root() = request { ROOT }

  override suspend fun list(folderId: String) = request { files.values.map { RemoteFile(it.id, it.properties, sha(it.content)) } }

  override suspend fun read(fileId: String): String {
    onRead?.invoke()
    return request { String(file(fileId).content) }
  }

  override suspend fun readBytes(fileId: String) = request { file(fileId).content }

  override suspend fun create(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    content: String,
  ) = createBytes(folderId, name, properties, content.toByteArray(), "application/json")

  override suspend fun createBytes(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    bytes: ByteArray,
    mime: String,
  ) = request {
    if (refused != null && properties["name"] == refused) throw DriveException(400, "Bad request")
    val id = "file-${next++}"
    put(id, name, properties, bytes, 1)
    id
  }

  override suspend fun write(
    fileId: String,
    properties: Map<String, String>,
    content: String,
  ) = request {
    val before = file(fileId)
    // like Drive: the properties given replace those of the same name, the others stay
    put(fileId, before.name, before.properties + properties, content.toByteArray(), before.version + 1)
  }

  override suspend fun delete(fileId: String) =
    request {
      if (files.remove(fileId) != null) changes += fileId
    }

  override suspend fun version(fileId: String) = request { file(fileId).version.toString() }

  override suspend fun startPageToken() = request { changes.size.toString() }

  override suspend fun changes(pageToken: String) =
    request {
      val since = changes.drop(pageToken.toInt()).distinct()
      val list =
        since.map { id ->
          val file = files[id]
          DriveChange(id, removed = file == null, file = file?.let { DriveFile(it.id, it.properties, sha(it.content)) })
        }
      list to changes.size.toString()
    }

  override suspend fun accountEmail(): String? = request { account }

  override suspend fun canEdit(fileId: String) = request { file(fileId).let { true } }

  override suspend fun share(
    fileId: String,
    email: String,
    readOnly: Boolean,
  ) = Unit

  override suspend fun permissions(fileId: String) = emptyList<DrivePermission>()

  override suspend fun removePermission(
    fileId: String,
    permissionId: String,
  ) = Unit

  private companion object {
    const val ROOT = "root"
  }
}

/** Another person's Drive: their own files, and [sharedFile] that belongs to [owner]. */
class GuestDrive(
  private val owner: FakeDrive,
  private val sharedFile: String,
  private val own: FakeDrive = FakeDrive("camille@example.com"),
) : SyncStore by own {
  override suspend fun read(fileId: String) = if (fileId == sharedFile) owner.read(fileId) else own.read(fileId)

  override suspend fun version(fileId: String) = if (fileId == sharedFile) owner.version(fileId) else own.version(fileId)

  override suspend fun canEdit(fileId: String) = if (fileId == sharedFile) owner.canEdit(fileId) else own.canEdit(fileId)

  override suspend fun write(
    fileId: String,
    properties: Map<String, String>,
    content: String,
  ) = if (fileId == sharedFile) owner.write(fileId, properties, content) else own.write(fileId, properties, content)
}
