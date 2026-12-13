package fr.tzimmer.indexnotes.domain

/** Un dossier, tel que l'interface le manipule. */
data class Folder(
  val id: String,
  val parentId: String?,
  val name: String,
  val createdAt: Long,
  val updatedAt: Long,
  // dans « Supprimés récemment » depuis ce moment ; null : actif
  val deletedAt: Long? = null,
)

/** Une note, telle que l'interface la manipule. */
data class Note(
  val id: String,
  val folderId: String?,
  val title: String,
  val body: String,
  val createdAt: Long,
  val updatedAt: Long,
  val pinned: Boolean = false,
  val deletedAt: Long? = null,
  val locked: Boolean = false,
  val reminderAt: Long? = null,
)

/**
 * Un dossier à sa place dans l'arborescence : [depth] 0 pour un dossier à la racine, 1 pour
 * un sous-dossier… [noteCount] compte ses notes et celles de ses sous-dossiers.
 */
data class FolderNode(
  val folder: Folder,
  val depth: Int,
  val noteCount: Int,
  val hasChildren: Boolean,
)

/** L'ordre d'une liste de notes ; les notes épinglées restent toujours en tête. */
enum class SortOrder {
  MODIFIED,
  CREATED,
  TITLE,
}
