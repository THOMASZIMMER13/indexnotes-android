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

  @Query("UPDATE folders SET deletedAt = :at, updatedAt = :at, dirty = 1 WHERE id IN (:ids)")
  suspend fun moveToTrash(
    ids: List<String>,
    at: Long,
  )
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

  @Query("DELETE FROM notes WHERE id = :id")
  suspend fun delete(id: String)
}
