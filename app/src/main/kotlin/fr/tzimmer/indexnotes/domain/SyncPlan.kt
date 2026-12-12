package fr.tzimmer.indexnotes.domain

/** Ce que synchronise IndexNotes : un dossier ou une note, chacun dans son fichier sur Drive. */
enum class SyncKind {
  FOLDER,
  NOTE,
}

/** Un élément du téléphone, vu par la synchronisation. [empty] : une note sans titre ni texte. */
data class LocalRecord(
  val id: String,
  val kind: SyncKind,
  val updatedAt: Long,
  val dirty: Boolean,
  val empty: Boolean = false,
)

/** Un élément de Google Drive : son fichier et la date de modification de l'élément qu'il contient. */
data class RemoteRecord(
  val id: String,
  val kind: SyncKind,
  val fileId: String,
  val updatedAt: Long,
)

/** Une étape de la synchronisation. */
sealed interface SyncAction {
  val id: String
  val kind: SyncKind

  /** Envoyer l'élément du téléphone : nouveau fichier si [fileId] est null, sinon le remplacer. */
  data class Upload(
    override val id: String,
    override val kind: SyncKind,
    val fileId: String?,
  ) : SyncAction

  /** Télécharger le fichier de Drive pour remplacer (ou créer) l'élément du téléphone. */
  data class Download(
    override val id: String,
    override val kind: SyncKind,
    val fileId: String,
  ) : SyncAction

  /** Déjà identique des deux côtés : l'élément n'est plus « à synchroniser ». */
  data class MarkClean(
    override val id: String,
    override val kind: SyncKind,
    val updatedAt: Long,
  ) : SyncAction
}

/**
 * Le plan d'une synchronisation, élément par élément, la modification la plus récente gagnant :
 * - seulement sur le téléphone : envoyé ;
 * - seulement sur Drive : téléchargé ;
 * - des deux côtés : le plus récent remplace l'autre ; à égalité, rien à transférer.
 *
 * Une note vide (créée puis laissée vide) n'est jamais envoyée : elle n'est pas gardée.
 * Les dossiers passent avant les notes, pour qu'une note arrive toujours après son dossier.
 */
fun planSync(
  local: List<LocalRecord>,
  remote: List<RemoteRecord>,
): List<SyncAction> {
  val remoteById = remote.associateBy { it.kind to it.id }
  val localById = local.associateBy { it.kind to it.id }
  val actions = mutableListOf<SyncAction>()

  for (item in local) {
    val match = remoteById[item.kind to item.id]
    when {
      match == null && item.empty -> Unit
      match == null -> actions += SyncAction.Upload(item.id, item.kind, fileId = null)
      item.updatedAt > match.updatedAt -> actions += SyncAction.Upload(item.id, item.kind, match.fileId)
      match.updatedAt > item.updatedAt -> actions += SyncAction.Download(item.id, item.kind, match.fileId)
      item.dirty -> actions += SyncAction.MarkClean(item.id, item.kind, item.updatedAt)
    }
  }

  for (item in remote) {
    if (localById[item.kind to item.id] == null) actions += SyncAction.Download(item.id, item.kind, item.fileId)
  }

  return actions.sortedBy { if (it.kind == SyncKind.FOLDER) 0 else 1 }
}
