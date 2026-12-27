package fr.tzimmer.indexnotes.domain

/**
 * A file sent by another app is read only through a provider ("content://"), and never one of
 * IndexNotes' own: a path ("file://") would let any app make IndexNotes read its private files.
 */
fun isReadableShare(
  scheme: String?,
  authority: String?,
  ownPackage: String,
): Boolean {
  if (scheme != "content" || authority.isNullOrEmpty()) return false
  // "user@authority" names the same provider
  val provider = authority.substringAfterLast('@')
  return provider != ownPackage && provider.startsWith("$ownPackage.").not()
}
