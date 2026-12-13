package fr.tzimmer.indexnotes.domain

/**
 * What a shared-folder sync does besides the normal plan, when an item is on one side only.
 * [known] holds the items that were in the shared file at the previous sync: only those can
 * have been removed by someone, the others are new and are simply exchanged.
 */
data class ShareRemovals(
  // removed from the shared file by someone else, unchanged here: goes to the trash
  val trashLocally: List<LocalRecord>,
  // moved out of the folder or deleted for good here: leaves the shared file
  val dropFromFile: Set<String>,
)

/** The key of an item, as stored in preferences: "note:<id>" or "folder:<id>". */
fun shareKey(
  kind: SyncKind,
  id: String,
): String = if (kind == SyncKind.FOLDER) "folder:$id" else "note:$id"

/**
 * [local]: the items of the shared folder on this phone; [remote]: those of the shared file;
 * [elsewhere]: keys of items that exist on this phone outside the folder; [purged]: keys of
 * items deleted for good here.
 */
fun planShareRemovals(
  local: List<LocalRecord>,
  remote: List<RemoteRecord>,
  known: Set<String>,
  elsewhere: Set<String>,
  purged: Set<String>,
): ShareRemovals {
  val remoteKeys = remote.map { shareKey(it.kind, it.id) }.toSet()
  val trash =
    local.filter {
      val key = shareKey(it.kind, it.id)
      key in known && key !in remoteKeys && it.dirty.not()
    }
  val drop = remoteKeys.filter { it in purged || (it in known && it in elsewhere) }.toSet()
  return ShareRemovals(trash, drop)
}

private val DRIVE_ID = Regex("[A-Za-z0-9_-]{20,}")

/**
 * The Drive file id found in what the user pasted: a Drive link, an IndexNotes invitation
 * link or the id itself. Null when there is none.
 */
fun driveFileId(text: String): String? {
  val value = text.trim()
  val marked = Regex("(?:/d/|[?&#]id=|[?&#]file=)([A-Za-z0-9_-]{20,})").find(value)
  if (marked != null) return marked.groupValues[1]
  return value.takeIf { DRIVE_ID.matches(it) }
}
