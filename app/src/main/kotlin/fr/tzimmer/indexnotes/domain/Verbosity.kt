package fr.tzimmer.indexnotes.domain

/** How much TalkBack hears about a note in a list. */
enum class Verbosity {
  /** Title, date, start of the text, pinned, locked, reminder. */
  DETAILED,

  /** Title, date and the marks, without the start of the text. */
  NORMAL,

  /** Title and the marks only. */
  BRIEF,
}

/**
 * What TalkBack reads for a note in a list. [found]: the passage found by a search, always
 * read since it is why the note is there; [marks]: "épinglée", "verrouillée", the reminder.
 */
fun noteSpeech(
  title: String,
  modified: String,
  preview: String,
  found: String?,
  marks: List<String>,
  verbosity: Verbosity,
): String {
  val parts =
    when (verbosity) {
      Verbosity.DETAILED -> listOf(title, modified, found ?: preview) + marks
      Verbosity.NORMAL -> listOf(title, modified, found.orEmpty()) + marks
      Verbosity.BRIEF -> listOf(title, found.orEmpty()) + marks
    }
  return parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
}
