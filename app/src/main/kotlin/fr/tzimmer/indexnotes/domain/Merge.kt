package fr.tzimmer.indexnotes.domain

/** A line of a comparison: the same in both texts, only in the new one, or only in the old one. */
enum class DiffKind {
  SAME,
  ADDED,
  REMOVED,
}

data class DiffLine(
  val kind: DiffKind,
  val text: String,
)

// beyond this many line pairs, comparing would be too slow on a phone
private const val MAX_CELLS = 4_000_000

/**
 * For each line of [a], the line of [b] it is kept as (longest common sequence of lines), or
 * -1 when it was removed or changed. Null when the texts are too long to compare.
 */
private fun matches(
  a: List<String>,
  b: List<String>,
): IntArray? {
  if (a.size.toLong() * b.size > MAX_CELLS) return null
  val lengths = Array(a.size + 1) { IntArray(b.size + 1) }
  for (i in a.indices.reversed()) {
    for (j in b.indices.reversed()) {
      lengths[i][j] = if (a[i] == b[j]) lengths[i + 1][j + 1] + 1 else maxOf(lengths[i + 1][j], lengths[i][j + 1])
    }
  }
  val result = IntArray(a.size) { -1 }
  var i = 0
  var j = 0
  while (i < a.size && j < b.size) {
    when {
      a[i] == b[j] -> result[i++] = j++
      lengths[i + 1][j] >= lengths[i][j + 1] -> i++
      else -> j++
    }
  }
  return result
}

/** The lines of [old] and [new] in reading order, each one the same, added or removed. */
fun lineDiff(
  old: String,
  new: String,
): List<DiffLine> {
  val a = old.split('\n')
  val b = new.split('\n')
  val match = matches(a, b) ?: return a.map { DiffLine(DiffKind.REMOVED, it) } + b.map { DiffLine(DiffKind.ADDED, it) }
  val lines = mutableListOf<DiffLine>()
  var j = 0
  for (i in a.indices) {
    val target = match[i]
    if (target < 0) {
      lines += DiffLine(DiffKind.REMOVED, a[i])
      continue
    }
    while (j < target) lines += DiffLine(DiffKind.ADDED, b[j++])
    lines += DiffLine(DiffKind.SAME, a[i])
    j++
  }
  while (j < b.size) lines += DiffLine(DiffKind.ADDED, b[j++])
  return lines
}

/**
 * The text changed on both sides since [base], when the changes do not touch the same lines:
 * the changes of [mine] and of [theirs] are both kept. Null when they touch the same place (the
 * two versions are then kept side by side, as before).
 */
fun merge3(
  base: String,
  mine: String,
  theirs: String,
): String? {
  if (mine == theirs) return mine
  if (mine == base) return theirs
  if (theirs == base) return mine
  val o = base.split('\n')
  val a = mine.split('\n')
  val b = theirs.split('\n')
  val inMine = matches(o, a) ?: return null
  val inTheirs = matches(o, b) ?: return null

  val result = mutableListOf<String>()
  var lastO = -1
  var lastA = -1
  var lastB = -1
  // the lines kept unchanged on both sides anchor the merge; the end of the texts closes it
  val anchors = o.indices.filter { inMine[it] >= 0 && inTheirs[it] >= 0 } + o.size
  for (anchor in anchors) {
    val atA = if (anchor == o.size) a.size else inMine[anchor]
    val atB = if (anchor == o.size) b.size else inTheirs[anchor]
    // both sides must move forward together, or the anchor is not usable
    if (atA <= lastA || atB <= lastB) continue
    val chunkO = o.subList(lastO + 1, anchor)
    val chunkA = a.subList(lastA + 1, atA)
    val chunkB = b.subList(lastB + 1, atB)
    result +=
      when {
        chunkA == chunkO -> chunkB
        chunkB == chunkO -> chunkA
        chunkA == chunkB -> chunkA
        else -> return null
      }
    if (anchor < o.size) result += o[anchor]
    lastO = anchor
    lastA = atA
    lastB = atB
  }
  return result.joinToString("\n")
}
