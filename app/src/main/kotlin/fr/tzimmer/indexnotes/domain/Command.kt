package fr.tzimmer.indexnotes.domain

/** What the command palette (Ctrl+K) and the keyboard shortcuts can do anywhere in the app. */
enum class Command(
  val shortcut: String?,
) {
  NEW_NOTE("Ctrl+N"),
  ALL_NOTES("Ctrl+L"),
  TASKS("Ctrl+T"),
  HOME("Ctrl+Maj+H"),
  SETTINGS("Ctrl+,"),
  TRASH(null),
  LOG(null),
  PALETTE("Ctrl+K"),
}

/**
 * The command of a key pressed with Ctrl ([key]: the key's own character, without Shift), or
 * null: Ctrl+K the palette, Ctrl+N a new note…
 */
fun commandForKey(
  ctrl: Boolean,
  shift: Boolean,
  key: Char,
): Command? {
  if (ctrl.not()) return null
  return when (key.lowercaseChar()) {
    'k' -> Command.PALETTE
    'n' -> Command.NEW_NOTE
    'l' -> Command.ALL_NOTES
    't' -> Command.TASKS
    ',' -> Command.SETTINGS
    'h' -> if (shift) Command.HOME else null
    else -> null
  }
}

/**
 * The items whose label matches what was typed, best first: labels starting with it, then
 * containing every word, then close to every word (one typing mistake). All of them when
 * nothing is typed.
 */
fun <T> rankByLabel(
  items: List<T>,
  query: String,
  label: (T) -> String,
): List<T> {
  val typed = normalize(query).trim()
  if (typed.isEmpty()) return items
  val words = typed.split(Regex("\\s+"))
  val starting = items.filter { normalize(label(it)).startsWith(typed) }
  val containing = items.filter { item -> normalize(label(item)).let { text -> words.all { text.contains(it) } } }
  val close = items.filter { fuzzyMatches(label(it), words) }
  return (starting + containing + close).distinct()
}
