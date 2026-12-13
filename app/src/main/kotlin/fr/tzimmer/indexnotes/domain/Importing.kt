package fr.tzimmer.indexnotes.domain

/** A note read from another app, with the folders it sat in ([folderPath], outermost first). */
data class ImportedNote(
  val folderPath: List<String>,
  val title: String,
  val body: String,
  val createdAt: Long? = null,
  val updatedAt: Long? = null,
  val pinned: Boolean = false,
)

// the invisible mark some editors put at the start of a file
private val BOM = Char(0xFEFF).toString()

private val FRONT_MATTER = Regex("""\A---\n.*?\n---\n""", RegexOption.DOT_MATCHES_ALL)
private val FIRST_HEADING = Regex("""^#\s+(.+)$""")

/** The folders and file name of a path inside an archive: "Vault/Travail/Idées.md". */
fun pathParts(path: String): List<String> = path.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }

/**
 * A Markdown or text file (Obsidian, Joplin, a OneNote export converted to Markdown…): the
 * title is its first "# " heading when it opens the file, otherwise the file name; YAML front
 * matter is left out.
 */
fun markdownToNote(
  path: String,
  content: String,
): ImportedNote {
  val parts = pathParts(path)
  val fileTitle = parts.lastOrNull().orEmpty().substringBeforeLast('.')
  val text = FRONT_MATTER.replace(content.removePrefix(BOM).replace("\r\n", "\n"), "")
  val lines = text.lines()
  val first = lines.indexOfFirst { it.isNotBlank() }
  val heading = lines.getOrNull(first)?.let { FIRST_HEADING.matchEntire(it.trim()) }
  return if (heading != null) {
    ImportedNote(parts.dropLast(1), heading.groupValues[1].trim(), lines.drop(first + 1).joinToString("\n").trim())
  } else {
    ImportedNote(parts.dropLast(1), fileTitle, text.trim())
  }
}

private val HTML_TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HTML_DROP = Regex("""<(head|script|style)[^>]*>.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HTML_BREAK = Regex("""<\s*(br|/p|/div|/h[1-6]|/tr)\s*/?>""", RegexOption.IGNORE_CASE)
private val HTML_ITEM = Regex("""<\s*li(\s[^>]*)?>""", RegexOption.IGNORE_CASE)
private val HTML_TAG = Regex("""<[^>]+>""")
private val BLANK_LINES = Regex("""\n{3,}""")

/** An HTML page (a OneNote or browser export): its text, line by line, without the markup. */
fun htmlToNote(
  path: String,
  content: String,
): ImportedNote {
  val parts = pathParts(path)
  val title =
    HTML_TITLE
      .find(content)
      ?.groupValues
      ?.get(1)
      ?.let { decodeEntities(it).trim() }
  var text = HTML_DROP.replace(content, "")
  text = HTML_ITEM.replace(text, "\n- ")
  text = HTML_BREAK.replace(text, "\n")
  text = decodeEntities(HTML_TAG.replace(text, ""))
  val body =
    BLANK_LINES
      .replace(
        text.lines().joinToString("\n") { it.trim() },
        "\n\n",
      ).trim()
  return ImportedNote(parts.dropLast(1), title?.ifBlank { null } ?: parts.lastOrNull().orEmpty().substringBeforeLast('.'), body)
}

private fun decodeEntities(text: String): String =
  text
    .replace("&nbsp;", " ")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.let { code -> String(Character.toChars(code)) } ?: it.value }
    .replace("&amp;", "&")

/** Files of an archive all inside one top folder ("MonCoffre/…"): that folder is left out. */
fun withoutCommonRoot(paths: List<List<String>>): List<List<String>> {
  val first = paths.firstOrNull()?.firstOrNull() ?: return paths
  val shared = paths.all { it.size > 1 && it.first() == first }
  return if (shared) paths.map { it.drop(1) } else paths
}

/** A Google Keep checklist as IndexNotes checkboxes. */
fun keepChecklist(items: List<Pair<String, Boolean>>): String =
  items.joinToString("\n") { (text, checked) -> "- [${if (checked) "x" else " "}] $text" }

/** Keep labels as tags at the end of the text ("#courses #maison"). */
fun withLabels(
  body: String,
  labels: List<String>,
): String {
  val tags = labels.mapNotNull { tagFromInput(it) }.distinct()
  if (tags.isEmpty()) return body
  val line = tags.joinToString(" ") { "#$it" }
  return if (body.isBlank()) line else body.trimEnd() + "\n\n" + line
}
