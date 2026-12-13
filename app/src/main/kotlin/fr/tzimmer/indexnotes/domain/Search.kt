package fr.tzimmer.indexnotes.domain

/**
 * What the user typed in the search field: groups of words that must all be there, joined by
 * "OR", and words that must not be there ("-lait"). "pain beurre OR confiture -lait".
 */
data class SearchQuery(
  val groups: List<List<String>>,
  val excluded: List<String>,
) {
  val words: List<String> get() = groups.flatten()
}

private val TOKEN = Regex("\"[^\"]*\"|\\S+")

fun parseSearch(input: String): SearchQuery {
  val groups = mutableListOf(mutableListOf<String>())
  val excluded = mutableListOf<String>()
  for (match in TOKEN.findAll(input)) {
    val token = match.value
    when {
      token == "OR" || token == "OU" || token == "|" -> {
        if (groups.last().isNotEmpty()) groups += mutableListOf<String>()
      }

      token.length > 1 && token.startsWith("-") -> {
        clean(token.drop(1))?.let { excluded += it }
      }

      else -> {
        clean(token)?.let { groups.last() += it }
      }
    }
  }
  return SearchQuery(groups.filter { it.isNotEmpty() }, excluded)
}

private fun clean(token: String): String? =
  token
    .replace("\"", " ")
    .trim()
    .replace(Regex("\\s+"), " ")
    .ifEmpty { null }

/** A word or phrase as an FTS5 term, searched as the start of a word ("cour" finds "courses"). */
private fun term(word: String) = "\"${word.replace("\"", "")}\"*"

/** The FTS5 expression of the query; null when it has no word to look for. */
fun ftsExpression(query: SearchQuery): String? {
  if (query.groups.isEmpty()) return null
  val groups = query.groups.joinToString(" OR ") { group -> group.joinToString(" AND ", "(", ")") { term(it) } }
  val excluded = query.excluded.joinToString("") { " NOT ${term(it)}" }
  return "($groups)$excluded"
}

/** The trigrams of the words, for the search with spelling mistakes; null below 3 letters. */
fun trigramExpression(words: List<String>): String? {
  val grams =
    words
      .flatMap { word -> normalize(word).split(' ') }
      .filter { it.length >= TRIGRAM }
      .flatMap { word -> word.windowed(TRIGRAM) }
      .distinct()
  return grams.takeIf { it.isNotEmpty() }?.joinToString(" OR ") { "\"$it\"" }
}

private const val TRIGRAM = 3
private val WORD = Regex("[\\p{L}\\p{N}]+")

/**
 * The text holds every searched word, give or take a typing mistake: one letter for a word of
 * 4 to 7 letters, two from 8. Short words must be there as they are.
 */
fun fuzzyMatches(
  text: String,
  words: List<String>,
): Boolean {
  val textWords = WORD.findAll(normalize(text)).map { it.value }.toSet()
  return words.flatMap { normalize(it).split(' ') }.filter { it.isNotBlank() }.all { word ->
    val allowed =
      when {
        word.length >= LONG_WORD -> 2
        word.length >= SHORT_WORD -> 1
        else -> 0
      }
    textWords.any { candidate -> candidate.startsWith(word) || editDistance(word, candidate.take(word.length + allowed)) <= allowed }
  }
}

private const val SHORT_WORD = 4
private const val LONG_WORD = 8

/** The number of letters to add, remove or change to go from [a] to [b] (Levenshtein). */
fun editDistance(
  a: String,
  b: String,
): Int {
  var previous = IntArray(b.length + 1) { it }
  for (i in a.indices) {
    val current = IntArray(b.length + 1)
    current[0] = i + 1
    for (j in b.indices) {
      val cost = if (a[i] == b[j]) 0 else 1
      current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
    }
    previous = current
  }
  return previous[b.length]
}
