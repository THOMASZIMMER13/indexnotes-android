package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.update.AppRelease
import org.json.JSONException
import org.json.JSONObject

/** Where the versions are published. A file from anywhere else is refused. */
internal const val RELEASES = "https://github.com/THOMASZIMMER13/indexnotes-android/releases/download/"

/**
 * A file published with each release (tools/ci/update-json.sh). Not the API of GitHub, which answers
 * 60 times an hour for one address: on a mobile network, many phones share theirs.
 */
internal const val LATEST = "https://github.com/THOMASZIMMER13/indexnotes-android/releases/latest/download/update.json"
private const val MAX_BYTES = 200L * 1024 * 1024
private val SHA256 = Regex("[0-9a-f]{64}")
private val VERSION = Regex("""^v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(.*)$""")

/**
 * [published] ("v0.3.1") is after [installed] ("0.3.0", or "0.3.1 (essai 57)": a trial of 0.3.1
 * comes before 0.3.1). A name that is not a version is never newer.
 */
internal fun isNewer(
  published: String,
  installed: String,
): Boolean {
  val new = VERSION.find(published)?.groupValues ?: return false
  val old = VERSION.find(installed)?.groupValues ?: return false
  // a trial is never proposed
  if (new[SUFFIX].isNotBlank()) return false
  for (part in 1 until SUFFIX) {
    val order = new[part].toInt().compareTo(old[part].toInt())
    if (order != 0) return order > 0
  }
  return "essai" in old[SUFFIX]
}

private const val SUFFIX = 4

/** The file that describes the latest release; null if it lacks what is needed to verify the APK. */
internal fun parseRelease(json: String): AppRelease? =
  try {
    val release = JSONObject(json)
    val url = release.getString("url")
    val size = release.getLong("size")
    val sha256 = release.getString("sha256").lowercase()
    if (SHA256.matches(sha256).not() || url.startsWith(RELEASES).not() || size !in 1..MAX_BYTES) {
      null
    } else {
      AppRelease(release.getString("version"), notesOf(release.optString("notes")), url, size, sha256)
    }
  } catch (_: JSONException) {
    null
  }

/** The notes of a version, as lines to read: without the marks of Markdown. */
internal fun notesOf(body: String): List<String> =
  body
    .lines()
    .map { line ->
      line
        .trim()
        .replace(Regex("""^(#+|[-*])\s+"""), "")
        .replace("**", "")
        .replace("`", "")
        .trim()
    }.filter { it.isNotEmpty() }
