package fr.tzimmer.indexnotes.data.update

import kotlinx.coroutines.flow.StateFlow

/** A published version of the app. */
data class AppRelease(
  val version: String,
  /** What it brings, one line each. */
  val notes: List<String>,
  val url: String,
  val size: Long,
  /** Of the APK, in lower-case hexadecimal. */
  val sha256: String,
)

enum class UpdateProblem {
  NETWORK,

  /** Nothing is published yet, or the page is not public. */
  NOTHING_PUBLISHED,
  NO_SPACE,

  /** Not the file announced: damaged on the way, or replaced. */
  DAMAGED,

  /** Not this app, or signed by someone else. */
  NOT_OURS,
  NOT_NEWER,

  /** Android refused to install it. */
  REFUSED,
}

sealed interface UpdateState {
  data object Idle : UpdateState

  data object Checking : UpdateState

  data object UpToDate : UpdateState

  data class Available(
    val release: AppRelease,
  ) : UpdateState

  data class Downloading(
    val release: AppRelease,
    val percent: Int,
  ) : UpdateState

  /** Received and verified: Android asks the user to confirm. */
  data class Installing(
    val release: AppRelease,
  ) : UpdateState

  data class Failed(
    val problem: UpdateProblem,
    val release: AppRelease?,
  ) : UpdateState
}

/** The version proposed, whatever is being done with it. */
val UpdateState.release: AppRelease?
  get() =
    when (this) {
      is UpdateState.Available -> release
      is UpdateState.Downloading -> release
      is UpdateState.Installing -> release
      is UpdateState.Failed -> release
      UpdateState.Idle, UpdateState.Checking, UpdateState.UpToDate -> null
    }

/** The updates of the app by itself. A version that comes from a store is updated by the store. */
interface AppUpdates {
  /** False: this version of the app does not update itself, and nothing about it is shown. */
  val available: Boolean
  val state: StateFlow<UpdateState>

  /** Looks for an update by itself, once a day at most, when the app opens. */
  val automatic: StateFlow<Boolean>

  /** The version that the user put off: no longer shown on the home screen, only in the settings. */
  val putOff: StateFlow<String?>

  /**
   * The version to propose now, in a window with « Mettre à jour »: each time the user asked for it,
   * and once for each version when it was found by itself.
   */
  val proposed: StateFlow<AppRelease?>

  /** The window was shown and closed, whatever the answer. */
  fun proposalAnswered()

  fun setAutomatic(enabled: Boolean)

  /** The app was opened. */
  fun onOpened()

  /** Asked by the user: the answer is always said. */
  fun check()

  fun putOff(release: AppRelease)

  /** Android lets this app install an update; otherwise the user allows it in the settings. */
  fun mayInstall(): Boolean

  /** Downloads, verifies, then hands over to Android, which asks for a confirmation. */
  fun install(release: AppRelease)

  fun cancel()
}
