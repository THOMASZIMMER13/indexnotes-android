package fr.tzimmer.indexnotes.data.log

private const val LINES = 8
private const val PACKAGE = "fr.tzimmer.indexnotes"

/**
 * An error in one line for the journal: its kind and where it happened in IndexNotes. Not its
 * message, which could hold the text of a note.
 */
fun crashSummary(error: Throwable): String {
  val causes = generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(LINES).toList()
  val origin = causes.last()
  val ours = origin.stackTrace.filter { it.className.startsWith(PACKAGE) }.ifEmpty { origin.stackTrace.toList() }
  val places = ours.take(LINES).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
  return causes.joinToString(" / ") { it.javaClass.simpleName } + " ; " + places
}
