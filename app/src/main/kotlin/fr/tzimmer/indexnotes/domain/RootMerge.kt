package fr.tzimmer.indexnotes.domain

/** A file of an "IndexNotes" Drive folder: [key] is "note:<id>", "folder:<id>"…, null if unknown. */
data class MergeFile(
  val fileId: String,
  val key: String?,
  val updatedAt: Long,
)

/** How to empty a duplicate "IndexNotes" folder into the one that is kept. */
data class RootMerge(
  // moved into the kept folder
  val move: List<String>,
  // erased: the older copy of an item present in both folders
  val delete: List<String>,
)

/**
 * Two phones connecting for the first time at the same moment can each create an "IndexNotes"
 * folder: the oldest is kept, and the files of the other one join it. An item found in both
 * keeps its most recent version; nothing else is lost.
 */
fun planRootMerge(
  kept: List<MergeFile>,
  duplicate: List<MergeFile>,
): RootMerge {
  val keptByKey = kept.filter { it.key != null }.associateBy { it.key }
  val move = mutableListOf<String>()
  val delete = mutableListOf<String>()
  for (file in duplicate) {
    val twin = file.key?.let { keptByKey[it] }
    when {
      twin == null -> {
        move += file.fileId
      }

      file.updatedAt > twin.updatedAt -> {
        delete += twin.fileId
        move += file.fileId
      }

      else -> {
        delete += file.fileId
      }
    }
  }
  return RootMerge(move, delete)
}
