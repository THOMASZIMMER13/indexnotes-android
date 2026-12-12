package fr.tzimmer.indexnotes.domain

import java.text.Normalizer
import java.util.Locale

/** Un texte sans accents ni majuscules, pour comparer et chercher. */
fun normalize(text: String): String =
  Normalizer
    .normalize(text, Normalizer.Form.NFD)
    .replace(DIACRITICS, "")
    .lowercase(Locale.ROOT)

private val DIACRITICS = Regex("\\p{Mn}+")

/** Le titre affiché et lu : le titre, sinon la première ligne du texte, sinon [fallback]. */
fun displayTitle(
  note: Note,
  fallback: String,
): String =
  note.title.trim().ifEmpty {
    // une note verrouillée ne livre jamais sa première ligne comme titre
    if (note.locked) return fallback
    note.body
      .lineSequence()
      .map { it.trim() }
      .firstOrNull { it.isNotEmpty() } ?: fallback
  }

/** Le début du texte, sur une ligne, pour la liste (sans répéter la ligne servant de titre). */
fun excerpt(
  note: Note,
  maxLength: Int = 80,
): String {
  // une note verrouillée ne montre rien de son texte
  if (note.locked) return ""
  val lines =
    note.body
      .lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .toList()
  val text = (if (note.title.isBlank()) lines.drop(1) else lines).joinToString(" ")
  return if (text.length <= maxLength) text else text.take(maxLength).trimEnd() + "…"
}

/**
 * Si la note correspond à la recherche : chaque mot de [query] doit se trouver dans le titre
 * ou le texte, dans n'importe quel ordre, sans tenir compte des accents ni des majuscules.
 */
fun matches(
  note: Note,
  query: String,
): Boolean {
  val words = normalize(query).split(WHITESPACE).filter { it.isNotEmpty() }
  if (words.isEmpty()) return true
  // une note verrouillée ne se cherche que par son titre : son texte reste caché
  val haystack = normalize(if (note.locked) note.title else note.title + "\n" + note.body)
  return words.all { haystack.contains(it) }
}

private val WHITESPACE = Regex("\\s+")

/** Les notes dans l'ordre choisi, les épinglées en tête. */
fun sortNotes(
  notes: List<Note>,
  order: SortOrder,
  fallbackTitle: String = "",
): List<Note> {
  val byOrder: Comparator<Note> =
    when (order) {
      SortOrder.MODIFIED -> compareByDescending { it.updatedAt }
      SortOrder.CREATED -> compareByDescending { it.createdAt }
      SortOrder.TITLE -> compareBy { normalize(displayTitle(it, fallbackTitle)) }
    }
  return notes.sortedWith(compareByDescending<Note> { it.pinned }.then(byOrder))
}

/**
 * L'arborescence des dossiers à plat, dans l'ordre de lecture : chaque dossier suivi de ses
 * sous-dossiers, avec sa profondeur. Un dossier dont le parent n'existe plus est rangé à la
 * racine plutôt que perdu. [notes] sert à compter les notes de chaque branche.
 */
fun folderTree(
  folders: List<Folder>,
  notes: List<Note>,
): List<FolderNode> {
  val ids = folders.map { it.id }.toSet()
  val children = folders.groupBy { it.parentId?.takeIf { parent -> parent in ids } }
  val directCounts = notes.groupingBy { it.folderId }.eachCount()

  fun countOf(folder: Folder): Int = (directCounts[folder.id] ?: 0) + children[folder.id].orEmpty().sumOf { countOf(it) }

  val result = mutableListOf<FolderNode>()

  fun visit(
    folder: Folder,
    depth: Int,
  ) {
    val kids = children[folder.id].orEmpty().sortedBy { normalize(it.name) }
    result += FolderNode(folder, depth, countOf(folder), kids.isNotEmpty())
    kids.forEach { visit(it, depth + 1) }
  }

  children[null].orEmpty().sortedBy { normalize(it.name) }.forEach { visit(it, 0) }
  return result
}

/** Le dossier [folderId] et tous ses sous-dossiers, à toute profondeur. */
fun folderWithDescendants(
  folderId: String,
  folders: List<Folder>,
): Set<String> {
  val children = folders.groupBy { it.parentId }
  val result = mutableSetOf<String>()
  val pending = ArrayDeque(listOf(folderId))
  while (pending.isNotEmpty()) {
    val id = pending.removeFirst()
    if (result.add(id)) children[id].orEmpty().forEach { pending.add(it.id) }
  }
  return result
}
