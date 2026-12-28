package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.update.AppRelease
import org.json.JSONException
import org.json.JSONObject

/** Where the versions are published. A file from anywhere else is refused. */
internal const val RELEASES = "https://github.com/THOMASZIMMER13/indexnotes-android/releases/download/"
internal const val LATEST = "https://api.github.com/repos/THOMASZIMMER13/indexnotes-android/releases/latest"
private const val APK = "IndexNotes.apk"
private const val MAX_BYTES = 200L * 1024 * 1024
private val SHA256 = Regex("sha256:([0-9a-fA-F]{64})")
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

/** The answer of GitHub about its latest release; null if it lacks the APK or its SHA-256. */
internal fun parseRelease(json: String): AppRelease? =
  try {
    val release = JSONObject(json)
    val assets = release.getJSONArray("assets")
    (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == APK }?.let { asset ->
      val url = asset.getString("browser_download_url")
      val size = asset.getLong("size")
      val sha256 = SHA256.matchEntire(asset.optString("digest"))?.groupValues?.get(1)
      if (sha256 == null || url.startsWith(RELEASES).not() || size !in 1..MAX_BYTES) return null
      AppRelease(
        version = release.getString("tag_name").removePrefix("v"),
        notes = notesOf(release.optString("body")),
        url = url,
        size = size,
        sha256 = sha256.lowercase(),
      )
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
