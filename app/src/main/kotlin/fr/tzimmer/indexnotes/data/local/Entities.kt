package fr.tzimmer.indexnotes.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Un dossier. [parentId] le range dans un autre dossier (sous-dossiers, comme dans Notes
 * d'iOS) ; null pour un dossier à la racine. Les identifiants sont des UUID, créés sur le
 * téléphone : ils restent les mêmes une fois synchronisés avec Google Drive.
 *
 * [deletedAt] : le dossier est dans « Supprimés récemment » depuis ce moment (null : actif).
 * [dirty] : modifié depuis la dernière synchronisation.
 */
@Entity(
  tableName = "folders",
  indices = [Index("parentId")],
)
data class FolderEntity(
  @PrimaryKey val id: String,
  val parentId: String?,
  val name: String,
  val createdAt: Long,
  val updatedAt: Long,
  val position: Int = 0,
  val deletedAt: Long? = null,
  val dirty: Boolean = true,
  // la version (updatedAt) connue de Drive à la dernière synchronisation ; null : jamais synchronisé
  val syncedUpdatedAt: Long? = null,
)

/**
 * Une note. [folderId] : son dossier (null : aucun dossier, visible dans « Toutes les notes »).
 * [deletedAt] : dans « Supprimées récemment » depuis ce moment (null : active).
 */
@Entity(
  tableName = "notes",
  indices = [Index("folderId"), Index("updatedAt")],
  foreignKeys = [
    ForeignKey(
      entity = FolderEntity::class,
      parentColumns = ["id"],
      childColumns = ["folderId"],
      // un dossier supprimé définitivement laisse ses notes sans dossier, jamais perdues
      onDelete = ForeignKey.SET_NULL,
    ),
  ],
)
data class NoteEntity(
  @PrimaryKey val id: String,
  val folderId: String?,
  val title: String,
  val body: String,
  val createdAt: Long,
  val updatedAt: Long,
  val pinned: Boolean = false,
  val deletedAt: Long? = null,
  val dirty: Boolean = true,
  // verrouillée : son texte ne s'ouvre qu'après l'empreinte ou le code du téléphone
  val locked: Boolean = false,
  // la version (updatedAt) connue de Drive à la dernière synchronisation ; null : jamais synchronisée
  val syncedUpdatedAt: Long? = null,
  // le rappel : le moment où la notification doit s'afficher ; null : aucun
  val reminderAt: Long? = null,
)
