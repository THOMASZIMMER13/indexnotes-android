package fr.tzimmer.indexnotes.domain

/** What a line of a note is, for the reading mode and the voice. */
enum class BlockKind {
  HEADING,
  BULLET,
  CHECKED,
  UNCHECKED,
  TEXT,
}

/** A line of a note without its Markdown marks; [level] 1 to 6 for a heading. */
data class TextBlock(
  val kind: BlockKind,
  val text: String,
  val level: Int = 0,
)

private val HEADING_LINE = Regex("""^(#{1,6})\s+(.+)$""")
private val HEADING_PREFIX = Regex("""^#{1,6}\s+""")
private val CHECK_LINE = Regex("""^\s*[-*] \[([ xX])\]\s?(.*)$""")
private val BULLET_LINE = Regex("""^\s*[-*•]\s+(.+)$""")

/** The lines of a note, blank ones left out: "# Courses" is a heading, "- [x] Pain" a ticked box… */
fun textBlocks(body: String): List<TextBlock> =
  body
    .lines()
    .map { it.trimEnd() }
    .filter { it.isNotBlank() }
    .map { line ->
      HEADING_LINE.matchEntire(line.trim())?.let { TextBlock(BlockKind.HEADING, it.groupValues[2].trim(), it.groupValues[1].length) }
        ?: CHECK_LINE.matchEntire(line)?.let {
          TextBlock(if (it.groupValues[1].isBlank()) BlockKind.UNCHECKED else BlockKind.CHECKED, it.groupValues[2].trim())
        }
        ?: BULLET_LINE.matchEntire(line)?.let { TextBlock(BlockKind.BULLET, it.groupValues[1].trim()) }
        ?: TextBlock(BlockKind.TEXT, line.trim())
    }

/** Makes the line of the cursor a heading ("# "), or an ordinary line again. */
fun toggleHeading(
  text: String,
  cursor: Int,
): TextEdit {
  val at = cursor.coerceIn(0, text.length)
  val start = text.lastIndexOf('\n', at - 1).let { if (it < 0) 0 else it + 1 }
  val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
  val prefix = HEADING_PREFIX.find(text.substring(start, end))
  return if (prefix != null) {
    val length = prefix.value.length
    TextEdit(text.removeRange(start, start + length), (at - length).coerceAtLeast(start))
  } else {
    TextEdit(text.substring(0, start) + "# " + text.substring(start), at + 2)
  }
}

/**
 * What the voice reads: the title, then each line without its marks ("Pain, cochée"), cut in
 * pieces of at most [maxLength] characters, between two words.
 */
fun speechChunks(
  title: String,
  blocks: List<TextBlock>,
  checked: String,
  unchecked: String,
  maxLength: Int,
): List<String> {
  val parts =
    listOfNotNull(title.trim().ifEmpty { null }) +
      blocks.map {
        when (it.kind) {
          BlockKind.CHECKED -> "${it.text}, $checked"
          BlockKind.UNCHECKED -> "${it.text}, $unchecked"
          else -> it.text
        }
      }
  return parts.flatMap { split(it, maxLength) }
}

private fun split(
  text: String,
  maxLength: Int,
): List<String> {
  val pieces = mutableListOf<String>()
  var rest = text
  while (rest.length > maxLength) {
    val cut = rest.lastIndexOf(' ', maxLength).takeIf { it > 0 } ?: maxLength
    pieces += rest.substring(0, cut).trim()
    rest = rest.substring(cut).trim()
  }
  if (rest.isNotBlank()) pieces += rest
  return pieces
}
