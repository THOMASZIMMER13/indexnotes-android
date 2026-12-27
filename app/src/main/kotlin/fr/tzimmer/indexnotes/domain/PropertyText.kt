package fr.tzimmer.indexnotes.domain

/**
 * A file name short enough for a Drive property: at most [maxBytes] in UTF-8 (a letter can take
 * four), cut before its extension so that ".pdf" stays, never in the middle of a character.
 */
fun shortName(
  name: String,
  maxBytes: Int,
): String {
  if (name.toByteArray().size <= maxBytes) return name
  val dot = name.lastIndexOf('.')
  val extension = if (dot > 0 && name.length - dot <= MAX_EXTENSION) name.substring(dot) else ""
  val room = maxBytes - extension.toByteArray().size
  val kept = StringBuilder()
  var size = 0
  var index = 0
  while (index < name.length) {
    val character = name.codePointAt(index)
    val text = String(Character.toChars(character))
    size += text.toByteArray().size
    if (size > room) break
    kept.append(text)
    index += text.length
  }
  return kept.toString() + extension
}

private const val MAX_EXTENSION = 10
