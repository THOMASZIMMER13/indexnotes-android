package fr.tzimmer.indexnotes.domain

private val LINK = Regex("""\[\[([^\[\]\n]+)]]""")

/** The titles a text links to with "[[Titre]]", in order, each once. */
fun noteLinks(body: String): List<String> =
  LINK
    .findAll(body)
    .map { it.groupValues[1].trim() }
    .filter { it.isNotEmpty() }
    .distinctBy { normalize(it) }
    .toList()

/**
 * The note a link points to: the one whose title (as shown in the lists) is the link's text,
 * without accents or case. The most recently modified one when several have that title.
 */
fun resolveLink(
  title: String,
  notes: List<Note>,
  untitled: String,
): Note? {
  val wanted = normalize(title.trim())
  return notes
    .filter { it.deletedAt == null && normalize(displayTitle(it, untitled)) == wanted }
    .maxByOrNull { it.updatedAt }
}

/** The notes that link to [target]; a locked note's text stays hidden, so it is left out. */
fun backlinks(
  target: Note,
  notes: List<Note>,
  untitled: String,
): List<Note> =
  notes
    .filter { it.id != target.id && it.deletedAt == null && it.locked.not() }
    .filter { source -> noteLinks(source.body).any { resolveLink(it, notes, untitled)?.id == target.id } }
    .sortedByDescending { it.updatedAt }

/** The link the cursor is in ("[[Cou|rses]]" gives "Courses"), or null. */
fun linkAt(
  text: String,
  cursor: Int,
): String? =
  LINK
    .findAll(text)
    .firstOrNull { cursor in it.range.first..it.range.last + 1 }
    ?.groupValues
    ?.get(1)
    ?.trim()
    ?.ifEmpty { null }

/** Inserts "[[title]]" at the cursor, which goes after it. */
fun insertLink(
  text: String,
  cursor: Int,
  title: String,
): TextEdit {
  val at = cursor.coerceIn(0, text.length)
  val link = "[[${title.trim()}]]"
  return TextEdit(text.substring(0, at) + link + text.substring(at), at + link.length)
}

/** [body] with its links to the note named [from] now leading to [to]; the rest is untouched. */
fun renameLinks(
  body: String,
  from: String,
  to: String,
): String {
  val old = normalize(from.trim())
  return LINK.replace(body) { match -> if (normalize(match.groupValues[1].trim()) == old) "[[${to.trim()}]]" else match.value }
}

/** A title that a link can hold: no brackets, on one line. */
fun canBeLinked(title: String): Boolean = title.isNotBlank() && title.none { it == '[' || it == ']' || it == '\n' }
