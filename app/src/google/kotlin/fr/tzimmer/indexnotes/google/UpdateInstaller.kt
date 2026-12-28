package fr.tzimmer.indexnotes.google

import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import java.io.File
import java.io.IOException

/** The part of an update, or of the installation of another app, that Android does. */
interface UpdateInstaller {
  /** Why this APK can't replace the app; null when it can. */
  fun refusalOf(apk: File): UpdateProblem?

  /** Why this APK is not [app]; null when it is. */
  fun refusalOf(
    apk: File,
    app: OtherApp,
  ): UpdateProblem?

  /** Hands the APK of [packageName] over; the answer comes to [UpdateReceiver]. */
  @Throws(IOException::class)
  fun install(
    apk: File,
    packageName: String,
  )
}
