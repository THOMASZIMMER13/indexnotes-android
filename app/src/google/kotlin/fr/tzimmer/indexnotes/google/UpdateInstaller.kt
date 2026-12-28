package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.update.UpdateProblem
import java.io.File
import java.io.IOException

/** The part of an update that Android does. */
interface UpdateInstaller {
  /** Why this APK can't replace the app; null when it can. */
  fun refusalOf(apk: File): UpdateProblem?

  /** Hands the APK over; the answer comes to [UpdateReceiver]. */
  @Throws(IOException::class)
  fun install(apk: File)
}
