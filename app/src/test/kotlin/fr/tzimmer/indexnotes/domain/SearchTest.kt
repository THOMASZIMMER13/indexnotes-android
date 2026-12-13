package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchTest {
  @Test
  fun `words, OR, excluded words and phrases are understood`() {
    val query = parseSearch("pain beurre OR \"confiture de fraise\" -lait")

    assertEquals(listOf(listOf("pain", "beurre"), listOf("confiture de fraise")), query.groups)
    assertEquals(listOf("lait"), query.excluded)
  }

  @Test
  fun `the query becomes an FTS5 expression searching word starts`() {
    val expression = ftsExpression(parseSearch("pain beurre OR confiture -lait"))

    assertEquals("((\"pain\"* AND \"beurre\"*) OR (\"confiture\"*)) NOT \"lait\"*", expression)
    assertNull(ftsExpression(parseSearch("-lait")))
  }

  @Test
  fun `trigrams cover the words of three letters or more, without accents`() {
    assertEquals("\"ete\" OR \"our\" OR \"urs\" OR \"cou\"", trigramExpression(listOf("été", "ours", "cou")))
    assertNull(trigramExpression(listOf("a", "de")))
  }

  @Test
  fun `a typing mistake is forgiven, not a different word`() {
    val text = "Acheter les courses du samedi au marché"

    assertTrue(fuzzyMatches(text, listOf("cources")))
    assertTrue(fuzzyMatches(text, listOf("marche", "samdi")))
    assertTrue(fuzzyMatches(text, listOf("cour")))
    assertFalse(fuzzyMatches(text, listOf("voiture")))
    assertFalse(fuzzyMatches(text, listOf("du", "vin")))
  }

  @Test
  fun `the edit distance counts the letters to change`() {
    assertEquals(0, editDistance("pain", "pain"))
    assertEquals(1, editDistance("pain", "bain"))
    assertEquals(2, editDistance("courses", "cuorses"))
  }
}
