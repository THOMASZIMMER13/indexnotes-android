package fr.tzimmer.indexnotes.domain

/** A line of the text where block navigation stops: where it starts, and what it is. */
data class BlockStop(
  val start: Int,
  val block: TextBlock,
)

/** Every line that is not blank, with its place in the text. */
fun blockStops(text: String): List<BlockStop> {
  val stops = mutableListOf<BlockStop>()
  var start = 0
  for (line in text.split('\n')) {
    textBlocks(line).firstOrNull()?.let { stops += BlockStop(start, it) }
    start += line.length + 1
  }
  return stops
}

/**
 * The next block after the line of [cursor] ([forward]), or the one before it; only headings
 * when [headingsOnly]. Null at the end (or the start) of the text.
 */
fun nearbyBlock(
  text: String,
  cursor: Int,
  forward: Boolean,
  headingsOnly: Boolean,
): BlockStop? {
  val at = cursor.coerceIn(0, text.length)
  val lineStart = if (at == 0) 0 else text.lastIndexOf('\n', at - 1) + 1
  val stops = blockStops(text).filter { headingsOnly.not() || it.block.kind == BlockKind.HEADING }
  return if (forward) stops.firstOrNull { it.start > lineStart } else stops.lastOrNull { it.start < lineStart }
}
