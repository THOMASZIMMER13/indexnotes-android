package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.JsonClass
import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteEntity

/**
 * Le contenu d'un fichier « folder-<id>.json » sur Google Drive : le dossier entier, y compris
 * sa suppression ([deletedAt]), pour qu'elle se propage aux autres appareils.
 */
@JsonClass(generateAdapter = true)
data class FolderPayload(
  val id: String,
  val parentId: String?,
  val name: String,
  val createdAt: Long,
  val updatedAt: Long,
  val position: Int = 0,
  val deletedAt: Long? = null,
)

/** Le contenu d'un fichier « note-<id>.json » sur Google Drive. */
@JsonClass(generateAdapter = true)
data class NotePayload(
  val id: String,
  val folderId: String?,
  val title: String,
  val body: String,
  val createdAt: Long,
  val updatedAt: Long,
  val pinned: Boolean = false,
  val deletedAt: Long? = null,
  // absent des fichiers écrits avant le verrouillage : déverrouillée
  val locked: Boolean = false,
  // absent des fichiers écrits avant les rappels : aucun rappel
  val reminderAt: Long? = null,
  // le texte d'une note verrouillée est chiffré (VaultCrypto) : illisible sur Drive
  val encrypted: Boolean = false,
)

/** Un fichier de Drive, tel que la liste le décrit (ses propriétés d'app identifient l'élément). */
@JsonClass(generateAdapter = true)
data class DriveFile(
  val id: String,
  val appProperties: Map<String, String>? = null,
  // the SHA-256 of the file's content, computed by Drive
  val sha256Checksum: String? = null,
  val trashed: Boolean = false,
)

/** A file created, changed or removed since a page token of the changes list. */
@JsonClass(generateAdapter = true)
data class DriveChange(
  val fileId: String? = null,
  val removed: Boolean = false,
  val file: DriveFile? = null,
)

@JsonClass(generateAdapter = true)
data class DriveChangeList(
  val changes: List<DriveChange> = emptyList(),
  val nextPageToken: String? = null,
  val newStartPageToken: String? = null,
)

@JsonClass(generateAdapter = true)
data class DriveStartPageToken(
  val startPageToken: String,
)

@JsonClass(generateAdapter = true)
data class DriveFileList(
  val files: List<DriveFile> = emptyList(),
  val nextPageToken: String? = null,
)

/** Someone who can open a shared file: their name, address and role (writer, reader…). */
@JsonClass(generateAdapter = true)
data class DrivePermission(
  val id: String,
  val type: String? = null,
  val role: String? = null,
  val emailAddress: String? = null,
  val displayName: String? = null,
)

@JsonClass(generateAdapter = true)
data class DrivePermissionList(
  val permissions: List<DrivePermission> = emptyList(),
)

fun FolderEntity.toPayload() = FolderPayload(id, parentId, name, createdAt, updatedAt, position, deletedAt)

/** Reçu de Drive : à jour, donc plus « à synchroniser ». */
fun FolderPayload.toEntity() =
  FolderEntity(id, parentId, name, createdAt, updatedAt, position, deletedAt, dirty = false, syncedUpdatedAt = updatedAt)

fun NoteEntity.toPayload() = NotePayload(id, folderId, title, body, createdAt, updatedAt, pinned, deletedAt, locked, reminderAt)

fun NotePayload.toEntity() =
  NoteEntity(
    id,
    folderId,
    title,
    body,
    createdAt,
    updatedAt,
    pinned,
    deletedAt,
    dirty = false,
    locked = locked,
    syncedUpdatedAt = updatedAt,
    reminderAt = reminderAt,
  )
