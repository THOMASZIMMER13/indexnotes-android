package fr.tzimmer.indexnotes.domain

/** Ce que synchronise IndexNotes : un dossier ou une note, chacun dans son fichier sur Drive. */
enum class SyncKind {
  FOLDER,
  NOTE,
}

/**
 * Un élément du téléphone, vu par la synchronisation. [base] : la version de Drive connue à la
 * dernière synchronisation (null : jamais synchronisé, ou synchronisé avant cette information).
 * [empty] : une note sans titre ni texte.
 */
data class LocalRecord(
  val id: String,
  val kind: SyncKind,
  val updatedAt: Long,
  val dirty: Boolean,
  val empty: Boolean = false,
  val base: Long? = null,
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

  /**
   * Envoyer l'élément du téléphone : nouveau fichier si [fileId] est null, sinon le remplacer.
   * [overOlder] : le fichier remplacé vient d'un appareil en retard, son texte est à garder.
   */
  data class Upload(
    override val id: String,
    override val kind: SyncKind,
    val fileId: String?,
    val overOlder: Boolean = false,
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

  /**
   * Une note modifiée des deux côtés depuis la dernière synchronisation : la version de Drive
   * devient la note, celle du téléphone est gardée en copie « (conflit) ». Rien n'est perdu.
   */
  data class Conflict(
    override val id: String,
    override val kind: SyncKind,
    val fileId: String,
  ) : SyncAction
}

/**
 * Le plan d'une synchronisation, élément par élément :
 * - seulement sur le téléphone : envoyé ; seulement sur Drive : téléchargé ;
 * - modifié sur Drive seulement (sa version a changé depuis [LocalRecord.base]) : téléchargé ;
 * - modifié sur le téléphone seulement : envoyé ;
 * - modifié des deux côtés : une note devient un [SyncAction.Conflict] (deux versions gardées),
 *   un dossier garde la modification la plus récente.
 *
 * Sans [LocalRecord.base] (avant la première synchronisation avec cette information), la
 * modification la plus récente gagne, sauf pour une note modifiée ici : les textes sont comparés. Une note vide n'est jamais envoyée. Les dossiers passent
 * avant les notes, pour qu'une note arrive toujours après son dossier.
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
    if (match == null) {
      if (item.empty.not()) actions += SyncAction.Upload(item.id, item.kind, fileId = null)
      continue
    }
    planPair(item, match)?.let { actions += it }
  }

  for (item in remote) {
    if (localById[item.kind to item.id] == null) actions += SyncAction.Download(item.id, item.kind, item.fileId)
  }

  return actions.sortedBy { if (it.kind == SyncKind.FOLDER) 0 else 1 }
}

private fun planPair(
  item: LocalRecord,
  match: RemoteRecord,
): SyncAction? {
  val upload = SyncAction.Upload(item.id, item.kind, match.fileId)
  val download = SyncAction.Download(item.id, item.kind, match.fileId)
  val clean = SyncAction.MarkClean(item.id, item.kind, item.updatedAt)
  val base = item.base

  // sans version de référence : la modification la plus récente gagne, sauf pour une note dont le
  // téléphone a une modification à envoyer (rien ne dit d'où vient l'autre : on compare les textes)
  if (base == null) {
    return when {
      item.dirty && item.kind == SyncKind.NOTE && match.updatedAt != item.updatedAt -> SyncAction.Conflict(item.id, item.kind, match.fileId)
      match.updatedAt > item.updatedAt -> download
      match.updatedAt < item.updatedAt -> upload
      else -> clean
    }
  }

  // versions only go up: an older one than the last known comes from a late phone that filled an
  // emptied Drive. What this phone has is more recent.
  if (match.updatedAt < base) return upload.copy(overOlder = true)

  val remoteChanged = match.updatedAt != base
  return when {
    item.dirty.not() -> if (remoteChanged) download else null
    remoteChanged.not() -> upload
    item.kind == SyncKind.NOTE -> SyncAction.Conflict(item.id, item.kind, match.fileId)
    match.updatedAt > item.updatedAt -> download
    else -> upload
  }
}
