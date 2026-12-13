package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SearchFiltersTest {
  private val paris = ZoneId.of("Europe/Paris")
  private val now = ZonedDateTime.of(2026, 12, 13, 15, 30, 0, 0, paris).toInstant().toEpochMilli()
  private val today = startOfToday(now, paris)
  private val day = 24L * 60 * 60 * 1000

  private fun note(
    id: String,
    updated: Long,
    body: String = "",
    pinned: Boolean = false,
  ) = Note(id, null, id, body, 0, updated, pinned)

  private val notes =
    listOf(
      note("today", today + 1000, "#courses"),
      note("week", today - 3 * day, pinned = true),
      note("month", today - 20 * day, "#courses"),
      note("old", today - 90 * day),
    )

  @Test
  fun `the period keeps the notes modified since then`() {
    fun ids(period: Period) = filterNotes(notes, "", SearchFilters(period = period), today).map { it.id }

    assertEquals(listOf("today"), ids(Period.TODAY))
    assertEquals(listOf("today", "week"), ids(Period.WEEK))
    assertEquals(listOf("today", "week", "month"), ids(Period.MONTH))
    assertEquals(4, ids(Period.ALL).size)
  }

  @Test
  fun `pinned notes and a tag narrow the list, with the search words`() {
    assertEquals(listOf("week"), filterNotes(notes, "", SearchFilters(pinnedOnly = true), today).map { it.id })
    assertEquals(listOf("today", "month"), filterNotes(notes, "", SearchFilters(tag = "courses"), today).map { it.id })
    assertEquals(listOf("month"), filterNotes(notes, "mon", SearchFilters(tag = "courses"), today).map { it.id })
  }

  @Test
  fun `quick reminders are in one hour, or tomorrow at nine`() {
    assertEquals(now + 3_600_000, quickReminderAt(QuickReminder.IN_ONE_HOUR, now, paris))
    val tomorrow = ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, paris).toInstant().toEpochMilli()
    assertEquals(tomorrow, quickReminderAt(QuickReminder.TOMORROW_MORNING, now, paris))
  }

  @Test
  fun `a picked day and time give a local moment`() {
    val pickedDay = ZonedDateTime.of(2026, 12, 20, 0, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
    val expected = ZonedDateTime.of(2026, 12, 20, 18, 45, 0, 0, paris).toInstant().toEpochMilli()

    assertEquals(expected, reminderAt(pickedDay, 18, 45, paris))
  }
}
