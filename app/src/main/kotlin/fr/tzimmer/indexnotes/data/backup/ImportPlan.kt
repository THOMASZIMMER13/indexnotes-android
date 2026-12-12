package fr.tzimmer.indexnotes.data.backup

import fr.tzimmer.indexnotes.data.local.FolderEntity
import fr.tzimmer.indexnotes.data.local.NoteEntity
import fr.tzimmer.indexnotes.domain.normalize

/** Ce qu'une restauration va écrire, et son bilan à annoncer. */
data class ImportPlan(
  val folders: List<FolderEntity>,
  val notes: List<NoteEntity>,
  val foldersAdded: Int,
  val notesAdded: Int,
  val notesUpdated: Int,
  val duplicatesSkipped: Int,
)

/**
 * La fusion d'une sauvegarde avec ce qui est déjà sur le téléphone, sans rien perdre ni doubler :
 * - même identifiant : la version la plus récente gagne ;
 * - un dossier de même nom au même endroit est le même dossier (les notes y sont rangées) ;
 * - une note identique (même titre, même texte, même dossier) n'est pas ajoutée deux fois ;
 * - tout le reste est ajouté.
 * Ce qui est écrit est marqué « à synchroniser » pour rejoindre Google Drive.
 */
fun planImport(
  existingFolders: List<FolderEntity>,
  existingNotes: List<NoteEntity>,
  backupFolders: List<FolderEntity>,
  backupNotes: List<NoteEntity>,
): ImportPlan {
  val foldersById = existingFolders.associateBy { it.id }
  // l'identifiant d'un dossier de la sauvegarde, sur ce téléphone
  val folderIdMap = mutableMapOf<String, String>()
  val folderWrites = mutableListOf<FolderEntity>()
  var foldersAdded = 0

  // les parents d'abord : un sous-dossier se range sous son parent déjà reconnu
  for (folder in sortParentsFirst(backupFolders)) {
    val parentId = folder.parentId?.let { folderIdMap[it] ?: it }
    val sameId = foldersById[folder.id]
    val sameName =
      existingFolders.firstOrNull {
        it.deletedAt == null && it.parentId == parentId && normalize(it.name) == normalize(folder.name)
      }
    when {
      sameId != null -> {
        folderIdMap[folder.id] = folder.id
        if (folder.updatedAt >
          sameId.updatedAt
        ) {
          folderWrites += folder.copy(parentId = parentId, dirty = true, syncedUpdatedAt = sameId.syncedUpdatedAt)
        }
      }

      sameName != null && folder.deletedAt == null -> {
        folderIdMap[folder.id] = sameName.id
      }

      else -> {
        folderIdMap[folder.id] = folder.id
        folderWrites += folder.copy(parentId = parentId, dirty = true, syncedUpdatedAt = null)
        foldersAdded++
      }
    }
  }

  val knownFolderIds = existingFolders.map { it.id }.toSet() + folderWrites.map { it.id }
  val notesById = existingNotes.associateBy { it.id }
  val contentKeys = existingNotes.filter { it.deletedAt == null }.map { contentKey(it.folderId, it.title, it.body) }.toMutableSet()
  val noteWrites = mutableListOf<NoteEntity>()
  var notesAdded = 0
  var notesUpdated = 0
  var duplicates = 0

  for (note in backupNotes) {
    val folderId = note.folderId?.let { folderIdMap[it] ?: it }?.takeIf { it in knownFolderIds }
    val sameId = notesById[note.id]
    when {
      sameId != null -> {
        if (note.updatedAt > sameId.updatedAt) {
          noteWrites += note.copy(folderId = folderId, dirty = true, syncedUpdatedAt = sameId.syncedUpdatedAt)
          notesUpdated++
        } else {
          duplicates++
        }
      }

      note.deletedAt == null && contentKeys.contains(contentKey(folderId, note.title, note.body)) -> {
        duplicates++
      }

      else -> {
        noteWrites += note.copy(folderId = folderId, dirty = true, syncedUpdatedAt = null)
        if (note.deletedAt == null) contentKeys += contentKey(folderId, note.title, note.body)
        notesAdded++
      }
    }
  }

  return ImportPlan(folderWrites, noteWrites, foldersAdded, notesAdded, notesUpdated, duplicates)
}

private fun contentKey(
  folderId: String?,
  title: String,
  body: String,
) = Triple(folderId, title.trim(), body.trim())

/** Les dossiers dans un ordre où chaque parent précède ses sous-dossiers. */
private fun sortParentsFirst(folders: List<FolderEntity>): List<FolderEntity> {
  val byId = folders.associateBy { it.id }

  fun depth(folder: FolderEntity): Int {
    var depth = 0
    var parent = folder.parentId?.let { byId[it] }
    val seen = mutableSetOf(folder.id)
    while (parent != null && seen.add(parent.id)) {
      depth++
      parent = parent.parentId?.let { byId[it] }
    }
    return depth
  }
  return folders.sortedBy { depth(it) }
}
