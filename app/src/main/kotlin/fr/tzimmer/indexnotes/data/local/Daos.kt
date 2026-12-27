package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A change is always dated after the one it replaces, even when this phone's clock runs late:
 * by a random step, so that two late phones never give the same date to different changes.
 */
private const val STEP = "1 + ABS(RANDOM() % 997)"

/** Accès aux dossiers. Les dossiers « supprimés récemment » sont exclus des listes actives. */
@Dao
interface FolderDao {
  @Query("SELECT * FROM folders WHERE deletedAt IS NULL ORDER BY position, name COLLATE NOCASE")
  fun observeActive(): Flow<List<FolderEntity>>

  @Query("SELECT * FROM folders WHERE id = :id")
  suspend fun get(id: String): FolderEntity?

  @Query("SELECT * FROM folders WHERE id = :id")
  fun observe(id: String): Flow<FolderEntity?>

  @Upsert
  suspend fun upsert(folder: FolderEntity)

  /** Tous les dossiers, y compris supprimés (la suppression se synchronise aussi). */
  @Query("SELECT * FROM folders")
  suspend fun getAll(): List<FolderEntity>

  /** Envoyé à Google Drive : n'est plus « à synchroniser », sauf s'il a changé entre-temps. */
  @Query("UPDATE folders SET dirty = 0, syncedUpdatedAt = :updatedAt WHERE id = :id AND updatedAt = :updatedAt")
  suspend fun markClean(
    id: String,
    updatedAt: Long,
  )

  /** Received from Drive: written only if the folder is still as it was ([expected]) when the sync read it. */
  @Transaction
  suspend fun replaceIfUnchanged(
    folder: FolderEntity,
    expected: Long?,
  ): Boolean {
    if (get(folder.id)?.updatedAt != expected) return false
    upsert(folder)
    return true
  }

  /** Changed here after being deleted elsewhere: sent again, later than the deletion. */
  @Query("UPDATE folders SET updatedAt = :at, dirty = 1 WHERE id = :id AND updatedAt < :at")
  suspend fun keep(
    id: String,
    at: Long,
  )

  /** About to be sent for the first time in this version, whether the answer arrives or not. */
  @Query("UPDATE folders SET syncedUpdatedAt = :version WHERE id = :id AND syncedUpdatedAt IS NULL")
  suspend fun firstSend(
    id: String,
    version: Long,
  )

  /** Another Google account: nothing is known of its Drive. */
  @Query("UPDATE folders SET syncedUpdatedAt = NULL")
  suspend fun forgetSync()

  @Query("UPDATE folders SET deletedAt = :at, updatedAt = MAX(:at, updatedAt + $STEP), dirty = 1 WHERE id IN (:ids)")
  suspend fun moveToTrash(
    ids: List<String>,
    at: Long,
  )

  @Query("UPDATE folders SET dirty = 1")
  suspend fun markAllDirty()

  /** « Supprimés récemment » : les plus récents d'abord. */
  @Query("SELECT * FROM folders WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
  fun observeTrashed(): Flow<List<FolderEntity>>

  @Query("DELETE FROM folders WHERE id = :id")
  suspend fun delete(id: String)
}

/** Accès aux notes. */
@Dao
interface NoteDao {
  @Query("SELECT * FROM notes WHERE deletedAt IS NULL")
  fun observeActive(): Flow<List<NoteEntity>>

  @Query("SELECT * FROM notes WHERE id = :id")
  suspend fun get(id: String): NoteEntity?

  @Query("SELECT * FROM notes WHERE id = :id")
  fun observe(id: String): Flow<NoteEntity?>

  @Upsert
  suspend fun upsert(note: NoteEntity)

  /** Toutes les notes, y compris supprimées (la suppression se synchronise aussi). */
  @Query("SELECT * FROM notes")
  suspend fun getAll(): List<NoteEntity>

  /** Envoyée à Google Drive : n'est plus « à synchroniser », sauf si elle a changé entre-temps. */
  @Query("UPDATE notes SET dirty = 0, syncedUpdatedAt = :updatedAt WHERE id = :id AND updatedAt = :updatedAt")
  suspend fun markClean(
    id: String,
    updatedAt: Long,
  )

  /** Le nombre d'éléments à synchroniser change : sert de déclencheur (anti-rebond). */
  @Query("SELECT (SELECT COUNT(*) FROM notes WHERE dirty = 1) + (SELECT COUNT(*) FROM folders WHERE dirty = 1)")
  fun observeDirtyCount(): kotlinx.coroutines.flow.Flow<Int>

  /** Received from Drive: written only if the note is still as it was ([expected]) when the sync read it. */
  @Transaction
  suspend fun replaceIfUnchanged(
    note: NoteEntity,
    expected: Long?,
  ): Boolean {
    if (get(note.id)?.updatedAt != expected) return false
    upsert(note)
    return true
  }

  // each change touches its own columns only: two at once (a text being saved while the note is
  // pinned) never undo each other

  @Query("UPDATE notes SET title = :title, body = :body, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun setContent(
    id: String,
    title: String,
    body: String,
    now: Long,
  )

  @Query("UPDATE notes SET pinned = :pinned, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun setPinned(
    id: String,
    pinned: Boolean,
    now: Long,
  )

  @Query("UPDATE notes SET folderId = :folderId, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun setFolder(
    id: String,
    folderId: String?,
    now: Long,
  )

  @Query("UPDATE notes SET locked = :locked, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun setLocked(
    id: String,
    locked: Boolean,
    now: Long,
  )

  /** Their folder is about to be deleted for good: the notes that stay go to the top level, everywhere. */
  @Query(
    "UPDATE notes SET folderId = NULL, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 " +
      "WHERE folderId = :folderId AND deletedAt IS NULL",
  )
  suspend fun leaveFolder(
    folderId: String,
    now: Long,
  )

  /** Deleted for good elsewhere: gone here too, unless it was changed since [expected]; 1 if gone. */
  @Query("DELETE FROM notes WHERE id = :id AND updatedAt = :expected")
  suspend fun deleteIfUnchanged(
    id: String,
    expected: Long,
  ): Int

  /** Changed here after being deleted elsewhere: sent again, later than the deletion. */
  @Query("UPDATE notes SET updatedAt = :at, dirty = 1 WHERE id = :id AND updatedAt < :at")
  suspend fun keep(
    id: String,
    at: Long,
  )

  /** About to be sent for the first time in this version, whether the answer arrives or not. */
  @Query("UPDATE notes SET syncedUpdatedAt = :version WHERE id = :id AND syncedUpdatedAt IS NULL")
  suspend fun firstSend(
    id: String,
    version: Long,
  )

  /** Another Google account: nothing is known of its Drive. */
  @Query("UPDATE notes SET syncedUpdatedAt = NULL")
  suspend fun forgetSync()

  @Query("UPDATE notes SET deletedAt = :at, updatedAt = MAX(:at, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun moveToTrash(
    id: String,
    at: Long,
  )

  @Query(
    "UPDATE notes SET deletedAt = :at, updatedAt = MAX(:at, updatedAt + $STEP), dirty = 1 " +
      "WHERE folderId IN (:folderIds) AND deletedAt IS NULL",
  )
  suspend fun moveFolderNotesToTrash(
    folderIds: List<String>,
    at: Long,
  )

  /** The locked notes are sent again (encrypted, once the vault key exists). */
  @Query("UPDATE notes SET dirty = 1 WHERE locked = 1")
  suspend fun markLockedDirty()

  @Query("UPDATE notes SET dirty = 1")
  suspend fun markAllDirty()

  /** Only the reminder changes: a text being typed in the editor is never overwritten. */
  @Query("UPDATE notes SET reminderAt = :at, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id")
  suspend fun setReminder(
    id: String,
    at: Long?,
    now: Long,
  )

  /** The reminder [at] has rung: removed, unless it was changed meanwhile. */
  @Query("UPDATE notes SET reminderAt = NULL, updatedAt = MAX(:now, updatedAt + $STEP), dirty = 1 WHERE id = :id AND reminderAt = :at")
  suspend fun clearReminder(
    id: String,
    at: Long,
    now: Long,
  )

  @Query("DELETE FROM notes WHERE id = :id")
  suspend fun delete(id: String)

  /** « Supprimées récemment » : les plus récentes d'abord. */
  @Query("SELECT * FROM notes WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
  fun observeTrashed(): Flow<List<NoteEntity>>
}
