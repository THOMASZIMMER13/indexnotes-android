package fr.tzimmer.indexnotes.domain

/** Combien de jours une note ou un dossier reste dans « Supprimés récemment ». */
const val TRASH_DAYS = 30

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Les jours qu'il reste avant la suppression définitive (0 : expiré). */
fun trashDaysLeft(
  deletedAt: Long,
  now: Long,
): Int = (TRASH_DAYS - ((now - deletedAt) / DAY_MS).toInt()).coerceAtLeast(0)

/** Supprimé depuis plus de [TRASH_DAYS] jours : à effacer définitivement. */
fun isTrashExpired(
  deletedAt: Long,
  now: Long,
): Boolean = now - deletedAt >= TRASH_DAYS * DAY_MS

/** Une case d'une liste à cocher : sa ligne dans le texte, son libellé, son état. */
data class ChecklistItem(
  val line: Int,
  val text: String,
  val checked: Boolean,
)

// « - [ ] texte » ou « - [x] texte » (Markdown) ; « * » accepté aussi
private val CHECKLIST_LINE = Regex("""^(\s*[-*] \[)([ xX])(\]\s?)(.*)$""")

/** Les cases à cocher d'un texte, dans l'ordre. */
fun checklistItems(body: String): List<ChecklistItem> =
  body.lines().mapIndexedNotNull { index, line ->
    CHECKLIST_LINE.matchEntire(line)?.let { match ->
      ChecklistItem(line = index, text = match.groupValues[4].trim(), checked = match.groupValues[2] != " ")
    }
  }

/** Le texte avec la case de la ligne [line] cochée ou décochée ; inchangé si ce n'est pas une case. */
fun toggleChecklistItem(
  body: String,
  line: Int,
): String {
  val lines = body.lines().toMutableList()
  val match = lines.getOrNull(line)?.let { CHECKLIST_LINE.matchEntire(it) } ?: return body
  val mark = if (match.groupValues[2] == " ") "x" else " "
  lines[line] = match.groupValues[1] + mark + match.groupValues[3] + match.groupValues[4]
  return lines.joinToString("\n")
}

/** Le texte avec une nouvelle case « [text] », non cochée, à la fin. */
fun addChecklistItem(
  body: String,
  text: String,
): String {
  val item = "- [ ] ${text.trim()}"
  return if (body.isBlank()) item else body.trimEnd('\n') + "\n" + item
}

/** La note en Markdown, pour l'exporter ou la partager : le titre en titre, puis le texte. */
fun toMarkdown(
  note: Note,
  fallbackTitle: String,
): String {
  val title = displayTitle(note, fallbackTitle)
  return if (note.body.isBlank()) "# $title\n" else "# $title\n\n${note.body.trimEnd()}\n"
}

/** Un nom de fichier sûr, tiré du titre. */
fun fileNameFor(
  note: Note,
  fallbackTitle: String,
  extension: String = "md",
): String =
  displayTitle(note, fallbackTitle)
    .replace(Regex("""[\\/:*?"<>|]"""), " ")
    .trim()
    .take(60)
    .ifEmpty { fallbackTitle } + "." + extension

/** La note en texte brut : le titre, une ligne vide, puis le texte. */
fun toPlainText(
  note: Note,
  fallbackTitle: String,
): String {
  val title = displayTitle(note, fallbackTitle)
  return if (note.body.isBlank()) "$title\n" else "$title\n\n${note.body.trimEnd()}\n"
}

/**
 * Le titre de la copie gardée lors d'un conflit : « Courses (conflit) » ; sans titre, la première
 * ligne du texte, sinon « Note ».
 */
fun conflictTitle(
  title: String,
  body: String,
): String {
  val base =
    title.trim().ifEmpty {
      body
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.take(60) ?: "Note"
    }
  return "$base (conflit)"
}
