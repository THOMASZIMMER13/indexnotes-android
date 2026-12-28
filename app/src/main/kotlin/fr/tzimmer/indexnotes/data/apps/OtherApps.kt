package fr.tzimmer.indexnotes.data.apps

import android.content.Context
import android.os.Build
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import kotlinx.coroutines.flow.StateFlow

/** The other apps of the author. The list is part of the app: nothing is asked to the network to show it. */
enum class OtherApp(
  val label: String,
  val packageName: String,
  /** SHA-256 of the certificate that signs it: a file signed by anyone else is refused. */
  val signer: String,
  /** The oldest Android it accepts. */
  val minSdk: Int,
  val page: String,
) {
  XFILES(
    label = "XFiles",
    packageName = "io.github.thomaszimmer13.xfiles",
    signer = "e2c44162a4d2cd48f13b9a9579dc2eb5168c980952c6cf2de3f41099db55a028",
    minSdk = 30,
    page = "https://github.com/THOMASZIMMER13/xfiles",
  ),
  LISIO(
    label = "Lisio",
    packageName = "org.grakovne.lissen.access.preview",
    signer = "51ab868e4b1bbd472fa7c6d1c3699f57fb9f2a8a0e4d6bdd6cbd60aa8a8c0c00",
    minSdk = 28,
    page = "https://github.com/THOMASZIMMER13/lisio-android",
  ),

  // signed with the sample key of React Native, which anyone has: for this one, only the address
  // of its repository, over https, says where the file comes from
  JELLYACCESS(
    label = "JellyAccess",
    packageName = "com.tzimmer.jellyaccess",
    signer = "fac61745dc0903786fb9ede62a962b399f7348f0bb6f899b8332667591033b9c",
    minSdk = 24,
    page = "https://github.com/THOMASZIMMER13/jellyaccess",
  ),
}

sealed interface OtherAppState {
  data object Absent : OtherAppState

  data object Installed : OtherAppState

  /** This phone has too old an Android. */
  data object Unsupported : OtherAppState

  /** Its size is being asked for. */
  data object Looking : OtherAppState

  /** Found: the user is asked before anything is downloaded. */
  data class Found(
    val size: Long,
  ) : OtherAppState

  data class Downloading(
    val percent: Int,
  ) : OtherAppState

  data object Installing : OtherAppState

  data class Failed(
    val problem: UpdateProblem,
  ) : OtherAppState
}

/** Shows the other apps, and installs them where this version of the app may do it. */
interface OtherApps {
  /** False: a button opens the page of each app instead. */
  val installsThem: Boolean
  val states: StateFlow<Map<OtherApp, OtherAppState>>

  /** An app may have been installed or removed meanwhile. */
  fun refresh()

  fun mayInstall(): Boolean

  /** Asks for the size of [app], to be told before downloading it. */
  fun look(app: OtherApp)

  /** The user gave up before the download. */
  fun giveUp(app: OtherApp)

  fun install(app: OtherApp)

  fun cancel()
}

/** What this phone says of the other apps, without the network. */
fun presenceOf(
  context: Context,
  app: OtherApp,
): OtherAppState =
  when {
    context.packageManager.getLaunchIntentForPackage(app.packageName) != null -> OtherAppState.Installed
    Build.VERSION.SDK_INT < app.minSdk -> OtherAppState.Unsupported
    else -> OtherAppState.Absent
  }
