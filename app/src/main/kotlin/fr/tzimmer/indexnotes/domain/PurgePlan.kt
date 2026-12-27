package fr.tzimmer.indexnotes.domain

/** How long Drive remembers that an item was deleted for good, for devices rarely turned on. */
const val TOMBSTONE_DAYS = 180

private const val DAY = 24L * 60 * 60 * 1000

/**
 * "This item was deleted for good", kept on Drive in place of its file. An item merely missing
 * from Drive (its folder was erased, another account…) is never deleted from a phone: only a
 * tombstone does that. [key]: "note:<id>", "folder:<id>" or "attachment:<id>".
 */
data class Tombstone(
  val key: String,
  val fileId: String,
  val purgedAt: Long,
  // the version that was deleted, when known
  val version: Long? = null,
)

/**
 * Deleted for good on this phone, not told to Drive yet. [base]: the version of Drive it had;
 * null when no sync of it was ever confirmed (a first upload whose answer was lost), then
 * [upTo] is the date of the note itself: a later file on Drive comes from someone else.
 */
data class PendingPurge(
  val base: Long?,
  val upTo: Long? = null,
) {
  fun covers(version: Long) = if (base != null) version == base else upTo == null || version <= upTo
}

/** A tombstone to write. */
data class Burial(
  val at: Long,
  val version: Long?,
)

/** A note or a folder of this phone, before the tombstones are applied. [dirty]: something of it is not sent yet. */
data class PurgeCandidate(
  val key: String,
  val kind: SyncKind,
  val updatedAt: Long,
  val dirty: Boolean,
  val trashed: Boolean,
)

/** What the deletions, made here or elsewhere, change on Drive and on this phone. */
data class PurgePlan(
  // the items of Drive that remain, one file each
  val live: List<RemoteRecord>,
  // files to erase from Drive: deleted items, copies in double, tombstones no longer needed
  val eraseFiles: List<String>,
  // tombstones to write, with their moment
  val bury: Map<String, Burial>,
  // unchanged here since: erased too
  val eraseHere: List<String>,
  // changed here since: kept, and sent again with a later date than the deletion
  val keepHere: Map<String, Long>,
)

/**
 * Applies the deletions for good, in both directions.
 *
 * [pending]: deleted for good on this phone since the last sync. An item changed on Drive since that version is not deleted:
 * someone still uses it; the same goes for [touched], the items with a file on Drive that this
 * phone never saw. [active]: the folders of this phone that still hold a visible item.
 */
fun planPurges(
  pending: Map<String, PendingPurge>,
  tombstones: List<Tombstone>,
  remote: List<RemoteRecord>,
  local: List<PurgeCandidate>,
  active: Set<String>,
  touched: Set<String>,
  now: Long,
): PurgePlan {
  val erase = mutableListOf<String>()
  val bury = mutableMapOf<String, Burial>()
  val eraseHere = mutableListOf<String>()
  val keepHere = mutableMapOf<String, Long>()

  // one file per item: the most recent, the same one on every device when they are equal
  val live = mutableMapOf<String, RemoteRecord>()
  for ((key, copies) in remote.groupBy { shareKey(it.kind, it.id) }) {
    val kept = copies.sortedWith(compareByDescending<RemoteRecord> { it.updatedAt }.thenBy { it.fileId }).first()
    live[key] = kept
    erase += (copies - kept).map { it.fileId }
  }
  val buried = mutableMapOf<String, Tombstone>()
  for ((key, copies) in tombstones.groupBy { it.key }) {
    val kept = copies.sortedWith(compareByDescending<Tombstone> { it.purgedAt }.thenBy { it.fileId }).first()
    buried[key] = kept
    erase += (copies - kept).map { it.fileId }
  }
  val here = local.associateBy { it.key }

  // deleted for good on this phone (unless a backup brought the item back since)
  for ((key, purge) in pending) {
    if (key in here || key in touched) continue
    val file = live[key]
    if (file == null) {
      if (purge.base != null && key !in buried) bury[key] = Burial(now, purge.base)
      continue
    }
    if (purge.covers(file.updatedAt).not()) continue
    erase += file.fileId
    live -= key
    bury[key] = Burial(maxOf(now, file.updatedAt + 1), file.updatedAt)
    buried.remove(key)?.let { erase += it.fileId }
  }

  for ((key, tombstone) in buried) {
    val file = live[key]
    if (file != null) {
      if (file.updatedAt > tombstone.purgedAt) {
        // used again since it was deleted
        erase += tombstone.fileId
        continue
      }
      erase += file.fileId
      live -= key
    }
    val item = here[key]
    if (item == null) {
      if (now - tombstone.purgedAt > TOMBSTONE_DAYS * DAY) erase += tombstone.fileId
      continue
    }
    val after = maxOf(now, tombstone.purgedAt + 1)
    when {
      // touched here after the deletion: sent again as it is
      item.updatedAt > tombstone.purgedAt -> Unit

      item.trashed -> eraseHere += key

      item.dirty || key in active -> keepHere[key] = after

      // this phone has a later version than the one deleted
      tombstone.version != null && item.updatedAt > tombstone.version -> keepHere[key] = after

      else -> eraseHere += key
    }
  }
  return PurgePlan(live.values.toList(), erase, bury, eraseHere, keepHere)
}

/** A file joined to a note on this phone. [sent]: its Drive file, [removed]: deleted here. */
data class LocalAttachment(
  val id: String,
  val noteId: String,
  val sent: String?,
  val removed: Boolean,
)

/** A file joined to a note on Drive. [sealed]: encrypted with the vault key. */
data class RemoteAttachment(
  val id: String,
  val fileId: String,
  val sealed: Boolean,
)

data class AttachmentPlan(
  val eraseFiles: List<String>,
  // removed here: marked as deleted on Drive, then forgotten
  val bury: List<String>,
  // removed on another device
  val forget: List<String>,
  // to send, with the readable files it replaces when its note has been locked since
  val send: Map<String, List<String>>,
  // already on Drive under this file
  val adopt: Map<String, String>,
  val receive: List<RemoteAttachment>,
)

/**
 * The files joined to notes: sent when missing from Drive, received when missing here. One is
 * deleted only when it was removed by hand here, or bears a tombstone ([buried]: their ids).
 * [mustSeal]: the notes that are locked, whose files must not stay readable on Drive.
 */
fun planAttachments(
  local: List<LocalAttachment>,
  remote: List<RemoteAttachment>,
  buried: Set<String>,
  mustSeal: Set<String>,
): AttachmentPlan {
  val erase = mutableListOf<String>()
  val bury = mutableListOf<String>()
  val forget = mutableListOf<String>()
  val send = mutableMapOf<String, List<String>>()
  val adopt = mutableMapOf<String, String>()
  val receive = mutableListOf<RemoteAttachment>()

  val stored = remote.groupBy { it.id }
  for (item in local) {
    val copies = stored[item.id].orEmpty()
    when {
      item.removed -> {
        erase += copies.map { it.fileId }
        bury += item.id
      }

      item.id in buried -> {
        erase += copies.map { it.fileId }
        forget += item.id
      }

      copies.isEmpty() -> {
        send[item.id] = emptyList()
      }

      item.noteId in mustSeal && copies.none { it.sealed } -> {
        send[item.id] = copies.map { it.fileId }
      }

      else -> {
        val kept = keptCopy(copies)
        erase += (copies - kept).map { it.fileId }
        if (item.sent != kept.fileId) adopt[item.id] = kept.fileId
      }
    }
  }
  val here = local.map { it.id }.toSet()
  for ((id, copies) in stored) {
    if (id in here) continue
    if (id in buried) erase += copies.map { it.fileId } else receive += keptCopy(copies)
  }
  return AttachmentPlan(erase, bury, forget, send, adopt, receive)
}

private fun keptCopy(copies: List<RemoteAttachment>): RemoteAttachment =
  copies.sortedWith(compareByDescending<RemoteAttachment> { it.sealed }.thenBy { it.fileId }).first()
