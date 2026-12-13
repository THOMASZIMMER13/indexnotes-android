package fr.tzimmer.indexnotes.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** How far back the last modification may go. */
enum class Period {
  ALL,
  TODAY,
  WEEK,
  MONTH,
}

/** The search filters; [withSubfolders] only means something inside a folder. */
data class SearchFilters(
  val withSubfolders: Boolean = false,
  val pinnedOnly: Boolean = false,
  val period: Period = Period.ALL,
  val tag: String? = null,
) {
  /** At least one filter narrows the list (the scope only widens it). */
  val narrows: Boolean get() = pinnedOnly || period != Period.ALL || tag != null
}

private const val DAY_MS = 24L * 60 * 60 * 1000

/** The first moment kept by [period]; [startOfToday] is midnight today, local time. */
fun periodStart(
  period: Period,
  startOfToday: Long,
): Long =
  when (period) {
    Period.ALL -> Long.MIN_VALUE
    Period.TODAY -> startOfToday
    Period.WEEK -> startOfToday - 6 * DAY_MS
    Period.MONTH -> startOfToday - 29 * DAY_MS
  }

/** Midnight today in [zone]. */
fun startOfToday(
  now: Long,
  zone: ZoneId = ZoneId.systemDefault(),
): Long =
  Instant
    .ofEpochMilli(now)
    .atZone(zone)
    .toLocalDate()
    .atStartOfDay(zone)
    .toInstant()
    .toEpochMilli()

/** The notes that match the search words and every filter. */
fun filterNotes(
  notes: List<Note>,
  query: String,
  filters: SearchFilters,
  startOfToday: Long,
  found: Set<String>? = null,
): List<Note> {
  val since = periodStart(filters.period, startOfToday)
  return notes.filter { note ->
    (if (found != null) note.id in found else matches(note, query)) &&
      (filters.pinnedOnly.not() || note.pinned) &&
      note.updatedAt >= since &&
      (filters.tag == null || filters.tag in noteTags(note))
  }
}

/** The quick choices of "Définir un rappel". */
enum class QuickReminder {
  IN_ONE_HOUR,
  TOMORROW_MORNING,
}

private const val HOUR_MS = 60L * 60 * 1000
private const val MORNING_HOUR = 9

/** The moment of a quick reminder: in one hour, or tomorrow at 9:00 local time. */
fun quickReminderAt(
  option: QuickReminder,
  now: Long,
  zone: ZoneId = ZoneId.systemDefault(),
): Long =
  when (option) {
    QuickReminder.IN_ONE_HOUR -> {
      now + HOUR_MS
    }

    QuickReminder.TOMORROW_MORNING -> {
      Instant
        .ofEpochMilli(now)
        .atZone(zone)
        .toLocalDate()
        .plusDays(1)
        .atTime(MORNING_HOUR, 0)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
    }
  }

/** A day picked in the calendar ([dateUtcMillis]: midnight UTC, as Material's picker gives it) at [hour]:[minute] local time. */
fun reminderAt(
  dateUtcMillis: Long,
  hour: Int,
  minute: Int,
  zone: ZoneId = ZoneId.systemDefault(),
): Long {
  val day: LocalDate = Instant.ofEpochMilli(dateUtcMillis).atZone(ZoneOffset.UTC).toLocalDate()
  return day
    .atTime(hour, minute)
    .atZone(zone)
    .toInstant()
    .toEpochMilli()
}
