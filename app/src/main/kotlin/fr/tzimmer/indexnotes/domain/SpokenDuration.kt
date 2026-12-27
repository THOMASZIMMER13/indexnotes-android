package fr.tzimmer.indexnotes.domain

/** The hours, minutes and seconds of a duration, to say it in words. */
data class SpokenDuration(
  val hours: Int,
  val minutes: Int,
  val seconds: Int,
)

fun spokenDuration(totalSeconds: Long): SpokenDuration {
  val total = totalSeconds.coerceAtLeast(0)
  return SpokenDuration((total / 3600).toInt(), (total % 3600 / 60).toInt(), (total % 60).toInt())
}
