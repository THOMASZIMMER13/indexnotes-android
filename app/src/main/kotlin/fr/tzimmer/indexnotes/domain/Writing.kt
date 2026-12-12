package fr.tzimmer.indexnotes.domain

/** Un texte modifié et la nouvelle place du curseur. */
data class TextEdit(
  val text: String,
  val cursor: Int,
)

private const val BULLET = "- "
private val CHECKBOX_PREFIX = Regex("""^\s*[-*] \[[ xX]\]""")

/**
 * Ajoute ou retire la puce « - » au début de la ligne où se trouve le curseur ; le curseur
 * suit le texte. Une case à cocher n'est pas touchée (elle a déjà son « - »).
 */
fun toggleBullet(
  text: String,
  cursor: Int,
): TextEdit {
  val at = cursor.coerceIn(0, text.length)
  val start = text.lastIndexOf('\n', at - 1).let { if (it < 0) 0 else it + 1 }
  val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
  val line = text.substring(start, end)
  if (CHECKBOX_PREFIX.containsMatchIn(line)) return TextEdit(text, at)

  return if (line.startsWith(BULLET)) {
    TextEdit(text.removeRange(start, start + BULLET.length), (at - BULLET.length).coerceAtLeast(start))
  } else {
    TextEdit(text.substring(0, start) + BULLET + text.substring(start), at + BULLET.length)
  }
}

/** Le nombre de mots d'un texte (suites de lettres, chiffres ou apostrophes). */
fun wordCount(text: String): Int = WORD.findAll(text).count()

private val WORD = Regex("""[\p{L}\p{N}'’]+""")

/**
 * L'historique « Annuler / Rétablir » d'un éditeur. Avant chaque modification, l'état quitté
 * est enregistré ; une frappe continue (moins de [coalesceMs] entre deux changements) ne compte
 * que pour une étape, comme dans un traitement de texte. Au plus [limit] étapes.
 */
class EditHistory<T>(
  private val limit: Int = 100,
  private val coalesceMs: Long = 1_000,
) {
  private val undoStack = ArrayDeque<T>()
  private val redoStack = ArrayDeque<T>()
  private var lastRecordAt: Long? = null

  val canUndo: Boolean get() = undoStack.isNotEmpty()
  val canRedo: Boolean get() = redoStack.isNotEmpty()

  /** [previous] est l'état avant la modification faite à [now] ; [step] force une étape à part. */
  fun record(
    previous: T,
    now: Long,
    step: Boolean = false,
  ) {
    val last = lastRecordAt
    if (step || last == null || now - last > coalesceMs) {
      undoStack.addLast(previous)
      if (undoStack.size > limit) undoStack.removeFirst()
    }
    lastRecordAt = now
    redoStack.clear()
  }

  /** L'état à rétablir pour annuler, [current] devenant rétablissable ; null s'il n'y a rien. */
  fun undo(current: T): T? {
    val state = undoStack.removeLastOrNull() ?: return null
    redoStack.addLast(current)
    lastRecordAt = null
    return state
  }

  fun redo(current: T): T? {
    val state = redoStack.removeLastOrNull() ?: return null
    undoStack.addLast(current)
    lastRecordAt = null
    return state
  }
}
