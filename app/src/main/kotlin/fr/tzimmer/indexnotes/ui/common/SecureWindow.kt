package fr.tzimmer.indexnotes.ui.common

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

// how many visible screens ask for the protection: going from one locked note to another, the
// new screen arrives before the old one leaves
private val holders = WeakHashMap<Window, Int>()

/** While [secure]: no screenshots, and the app is hidden in the list of recent apps. */
@Composable
fun SecureWindow(secure: Boolean) {
  val window = LocalActivity.current?.window
  DisposableEffect(secure, window) {
    if (secure && window != null) {
      holders[window] = (holders[window] ?: 0) + 1
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    onDispose {
      if (secure && window != null) {
        val left = (holders[window] ?: 1) - 1
        if (left > 0) {
          holders[window] = left
        } else {
          holders.remove(window)
          window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
      }
    }
  }
}
