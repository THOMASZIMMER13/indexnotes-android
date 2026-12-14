package fr.tzimmer.indexnotes.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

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

  @Query("UPDATE folders SET deletedAt = :at, updatedAt = :at, dirty = 1 WHERE id IN (:ids)")
  suspend fun moveToTrash(
    ids: List<String>,
    at: Long,
  )

  /** « Supprimés récemment » : les plus récents d'abord. */
  @Query("UPDATE folders SET dirty = 1")
  suspend fun markAllDirty()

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

  @Query("UPDATE notes SET deletedAt = :at, updatedAt = :at, dirty = 1 WHERE id = :id")
  suspend fun moveToTrash(
    id: String,
    at: Long,
  )

  @Query("UPDATE notes SET deletedAt = :at, updatedAt = :at, dirty = 1 WHERE folderId IN (:folderIds) AND deletedAt IS NULL")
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
  @Query("UPDATE notes SET reminderAt = :at, updatedAt = :now, dirty = 1 WHERE id = :id")
  suspend fun setReminder(
    id: String,
    at: Long?,
    now: Long,
  )

  /** The reminder [at] has rung: removed, unless it was changed meanwhile. */
  @Query("UPDATE notes SET reminderAt = NULL, updatedAt = :now, dirty = 1 WHERE id = :id AND reminderAt = :at")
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
