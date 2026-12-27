package fr.tzimmer.indexnotes.data.sync

import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.domain.MergeFile
import fr.tzimmer.indexnotes.domain.planRootMerge
import java.io.File
import java.io.IOException

/** A file of the remote store: its id and its properties (kind, entity id, update time…). */
data class RemoteFile(
  val id: String,
  val properties: Map<String, String>,
  // the SHA-256 of the content, when the storage gives it
  val sha256: String? = null,
)

/**
 * Where the notes are kept away from the phone. The sync only talks to this interface, so that
 * WebDAV, Nextcloud or a local folder can come next to Google Drive without touching it.
 * Every method can throw an IOException (network) or a store-specific error.
 */
interface RemoteStore {
  /** The name said to the user ("Google Drive"). */
  val name: String

  /** The IndexNotes folder of the store, created if needed; its id. */
  suspend fun root(): String

  /** The IndexNotes files in [folderId]. */
  suspend fun list(folderId: String): List<RemoteFile>

  suspend fun read(fileId: String): String

  /** A new file; its id. */
  suspend fun create(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    content: String,
  ): String

  suspend fun write(
    fileId: String,
    properties: Map<String, String>,
    content: String,
  )

  /** Erases the file; already gone is not an error. */
  suspend fun delete(fileId: String)

  /** A value that changes each time the file is written. */
  suspend fun version(fileId: String): String
}

/** A store whose files can be shared with other people (Google Drive). */
interface SharingStore : RemoteStore {
  /** [readOnly]: the person can read the folder, not change it. */
  suspend fun share(
    fileId: String,
    email: String,
    readOnly: Boolean,
  )

  suspend fun permissions(fileId: String): List<DrivePermission>

  suspend fun removePermission(
    fileId: String,
    permissionId: String,
  )
}

/** A file joined to a note, as read from the store. */
class JoinedFile(
  val properties: Map<String, String>,
  val content: ByteArray,
)

/** Everything the sync engine asks of its store: files of bytes, the list of changes, the account. */
interface SyncStore : SharingStore {
  /** Folders can be shared between people there. */
  val sharing: Boolean get() = true

  /** A new file of bytes (an attachment); its id. */
  suspend fun createBytes(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    bytes: ByteArray,
    mime: String,
  ): String

  /**
   * A new file with the content of [file] (an attachment); its id. A big one goes in pieces, and
   * goes on where it stopped if the network was lost: [key] recognizes it.
   */
  suspend fun createFile(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    file: File,
    mime: String,
    key: String,
  ): String = createBytes(folderId, name, properties, file.readBytes(), mime)

  suspend fun readBytes(fileId: String): ByteArray

  /** An attachment received: its content, and the properties that the list may not have given. */
  suspend fun readJoined(file: RemoteFile): JoinedFile = JoinedFile(file.properties, readBytes(file.id))

  /** Where the list of changes starts now. */
  suspend fun startPageToken(): String

  /** The changes since [pageToken], and the token for next time. */
  suspend fun changes(pageToken: String): Pair<List<DriveChange>, String>

  /** The address of the connected account; null when the store does not say. */
  suspend fun accountEmail(): String?

  suspend fun canEdit(fileId: String): Boolean
}

/** Google Drive, with the access token of this sync. */
class DriveStore(
  private val api: DriveApi,
  private val token: String,
  private val prefs: SyncPreferences,
  private val log: AppLog,
) : SyncStore {
  override val name = "Google Drive"

  override suspend fun startPageToken(): String = api.startPageToken(token)

  override suspend fun createBytes(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    bytes: ByteArray,
    mime: String,
  ): String = api.createBytes(token, folderId, name, properties, bytes, mime)

  override suspend fun createFile(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    file: File,
    mime: String,
    key: String,
  ): String {
    val size = file.length()
    if (size <= DriveApi.PIECE_BYTES) return createBytes(folderId, name, properties, file.readBytes(), mime)
    val known = prefs.uploadAddress(key)
    val resumed =
      known?.let {
        try {
          api.uploadedSoFar(token, it, size)
        } catch (error: DriveException) {
          // the address is a week old, or was refused: from the start
          if (error.code == HTTP_UNAUTHORIZED) throw error
          null
        }
      }
    val address =
      if (known != null && resumed != null) {
        known
      } else {
        api.startUpload(token, folderId, name, properties, mime, size).also { prefs.setUploadAddress(key, it) }
      }
    var progress = resumed ?: UploadProgress(null, 0)
    while (progress.fileId == null) {
      val before = progress.received
      progress = api.sendPiece(token, address, file, before)
      if (progress.fileId == null && progress.received <= before) throw IOException("Upload not advancing")
    }
    prefs.setUploadAddress(key, null)
    return requireNotNull(progress.fileId)
  }

  private companion object {
    const val HTTP_UNAUTHORIZED = 401
  }

  override suspend fun readBytes(fileId: String): ByteArray = api.downloadBytes(token, fileId)

  override suspend fun changes(pageToken: String) = api.changes(token, pageToken)

  /** The oldest "IndexNotes" folder; the others, made by two first connections at once, merged into it. */
  override suspend fun root(): String {
    val folders = api.rootFolders(token)
    val kept = folders.firstOrNull()?.id ?: api.findOrCreateRootFolder(token)
    for (duplicate in folders.drop(1)) mergeRoot(duplicate.id, kept)
    prefs.rootFolderId = kept
    return kept
  }

  private suspend fun mergeRoot(
    duplicateId: String,
    keptId: String,
  ) {
    fun filesOf(list: List<DriveFile>) =
      list.map { file ->
        val props = file.appProperties.orEmpty()
        val key = props[DriveApi.PROP_KIND]?.let { kind -> props[DriveApi.PROP_ID]?.let { "$kind:$it" } }
        MergeFile(file.id, key, props[DriveApi.PROP_UPDATED]?.toLongOrNull() ?: 0L)
      }
    val plan = planRootMerge(filesOf(api.listFiles(token, keptId)), filesOf(api.listFiles(token, duplicateId)))
    plan.move.forEach { api.move(token, it, from = duplicateId, to = keptId) }
    plan.delete.forEach { api.delete(token, it) }
    api.delete(token, duplicateId)
    log.log("Google Drive : deux dossiers « IndexNotes » réunis en un (${plan.move.size} fichiers déplacés)")
  }

  override suspend fun list(folderId: String) =
    api.listFiles(token, folderId).map {
      RemoteFile(it.id, it.appProperties.orEmpty(), it.sha256Checksum)
    }

  override suspend fun read(fileId: String) = api.download(token, fileId)

  override suspend fun create(
    folderId: String,
    name: String,
    properties: Map<String, String>,
    content: String,
  ) = api.create(token, folderId, name, properties, content)

  override suspend fun write(
    fileId: String,
    properties: Map<String, String>,
    content: String,
  ) = api.update(token, fileId, properties, content)

  override suspend fun delete(fileId: String) = api.delete(token, fileId)

  override suspend fun version(fileId: String) = api.version(token, fileId)

  override suspend fun share(
    fileId: String,
    email: String,
    readOnly: Boolean,
  ) = api.share(token, fileId, email, if (readOnly) "reader" else "writer")

  override suspend fun accountEmail(): String? = api.accountEmail(token)

  override suspend fun canEdit(fileId: String): Boolean = api.canEdit(token, fileId)

  override suspend fun permissions(fileId: String) = api.permissions(token, fileId)

  override suspend fun removePermission(
    fileId: String,
    permissionId: String,
  ) = api.removePermission(token, fileId, permissionId)
}
