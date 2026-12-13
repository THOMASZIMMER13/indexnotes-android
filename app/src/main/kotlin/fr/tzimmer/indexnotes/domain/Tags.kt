package fr.tzimmer.indexnotes.domain

import java.util.Locale

/** A tag and the number of notes that carry it. */
data class TagCount(
  val name: String,
  val count: Int,
)

// links and inline code are not searched: "site.fr/#ancre" or `#define` are not tags
private val URL = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://\S+|www\.\S+""")
private val CODE = Regex("`[^`\n]*`")

// "#courses", at the start of the text or after a space or punctuation: never "C#" nor "&#39;",
// and never a Markdown title ("# Titre", "## Titre")
private val TAG = Regex("""(?<![^\s(\[{,;:!?.])#([\p{L}\p{N}_][\p{L}\p{N}_-]*)""")

/** The tags of a text, in lower case, without the "#": "#Courses #idées" gives courses, idées. */
fun extractTags(text: String): Set<String> {
  val cleaned = CODE.replace(URL.replace(text, " "), " ")
  return TAG
    .findAll(cleaned)
    .map { it.groupValues[1].trimEnd('-', '_').lowercase(Locale.ROOT) }
    // "#1" or "#2026" is a number, not a tag
    .filter { tag -> tag.any { it.isLetter() } }
    .toSet()
}

/** The tags of a note; a locked note only shows those of its title. */
fun noteTags(note: Note): Set<String> = extractTags(if (note.locked) note.title else note.title + "\n" + note.body)

/** Every tag of [notes] with its number of notes, in alphabetical order. */
fun tagCounts(notes: List<Note>): List<TagCount> =
  notes
    .flatMap { noteTags(it) }
    .groupingBy { it }
    .eachCount()
    .map { (name, count) -> TagCount(name, count) }
    .sortedBy { normalize(it.name) }

/** What the user typed as a tag name ("#Idées", "mes courses"), as a tag; null if it is none. */
fun tagFromInput(input: String): String? = extractTags("#" + input.trim().trimStart('#').replace(Regex("\\s+"), "-")).firstOrNull()

/** Inserts "#[tag]" at [cursor], with a space on each side when needed. */
fun insertTag(
  text: String,
  cursor: Int,
  tag: String,
): TextEdit {
  val at = cursor.coerceIn(0, text.length)
  val before = text.substring(0, at)
  val after = text.substring(at)
  val lead = if (before.isEmpty() || before.last().isWhitespace()) "" else " "
  val trail = if (after.isNotEmpty() && after.first().isWhitespace()) "" else " "
  val inserted = "$lead#$tag$trail"
  return TextEdit(text = before + inserted + after, cursor = at + inserted.length)
}
