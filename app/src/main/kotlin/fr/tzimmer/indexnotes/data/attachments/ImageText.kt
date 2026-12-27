package fr.tzimmer.indexnotes.data.attachments

import java.io.File

/** The text of a photo (a letter, a label, a page), read on the phone itself: nothing leaves it. */
interface ImageText {
  /** False in the "libre" version: its reader is part of the Play services. */
  val available: Boolean

  suspend fun read(image: File): String
}
