package fr.tzimmer.indexnotes

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import fr.tzimmer.indexnotes.data.crypto.AutoLock
import fr.tzimmer.indexnotes.data.settings.AccessPreferences
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.domain.Command
import fr.tzimmer.indexnotes.domain.commandForKey
import fr.tzimmer.indexnotes.ui.common.AnnouncementHost
import fr.tzimmer.indexnotes.ui.common.Announcer
import fr.tzimmer.indexnotes.ui.common.LocalAccess
import fr.tzimmer.indexnotes.ui.common.LocalAnnouncer
import fr.tzimmer.indexnotes.ui.common.LocalNow
import fr.tzimmer.indexnotes.ui.navigation.AppNavHost
import fr.tzimmer.indexnotes.ui.navigation.LaunchAction
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme
import kotlinx.coroutines.delay
import javax.inject.Inject

/** L'unique activité. FragmentActivity : la fenêtre d'empreinte (notes verrouillées) en a besoin. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
  @Inject lateinit var announcer: Announcer

  @Inject lateinit var syncPreferences: SyncPreferences

  @Inject lateinit var accessPreferences: AccessPreferences

  @Inject lateinit var autoLock: AutoLock

  @Inject lateinit var updates: AppUpdates

  override fun onStart() {
    super.onStart()
    autoLock.onReturn(System.currentTimeMillis())
    updates.onOpened()
  }

  override fun onStop() {
    super.onStop()
    autoLock.onLeave(System.currentTimeMillis())
  }

  // a keyboard shortcut (Ctrl+K, Ctrl+N…), waiting for the navigation
  private var command by mutableStateOf<Command?>(null)

  override fun onKeyDown(
    keyCode: Int,
    event: KeyEvent,
  ): Boolean {
    if (event.repeatCount == 0) {
      val key = event.getUnicodeChar(0).takeIf { it > 0 }?.toChar()
      val found = key?.let { commandForKey(event.isCtrlPressed, event.isShiftPressed, it) }
      if (found != null) {
        command = found
        return true
      }
    }
    return super.onKeyDown(keyCode, event)
  }

  // la demande d'un raccourci ou du widget, en attente d'être traitée par la navigation
  private var launchAction by mutableStateOf<LaunchAction?>(null)

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    launchAction = LaunchAction.from(intent)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // pas une seconde fois après une rotation : la note a déjà été ouverte
    if (savedInstanceState == null) launchAction = LaunchAction.from(intent)
    enableEdgeToEdge()
    setContent {
      IndexNotesTheme {
        LaunchedEffect(Unit) {
          // after the first screen is read, so the message is not lost
          delay(NOTICE_DELAY_MS)
          syncPreferences.backgroundError?.let { reason ->
            syncPreferences.backgroundError = null
            announcer.announce(getString(R.string.sync_background_failed, reason))
          }
        }
        // l'heure, rafraîchie chaque minute, pour les dates relatives
        val now by produceState(System.currentTimeMillis()) {
          while (true) {
            delay(MINUTE_MS)
            value = System.currentTimeMillis()
          }
        }
        val access by accessPreferences.settings.collectAsStateWithLifecycle()
        CompositionLocalProvider(LocalAnnouncer provides announcer, LocalNow provides now, LocalAccess provides access) {
          Box(modifier = Modifier.fillMaxSize()) {
            AppNavHost(
              launchAction = launchAction,
              onLaunchActionHandled = { launchAction = null },
              command = command,
              onCommandHandled = { command = null },
            )
            // les messages annoncés, au-dessus de la barre de recherche du bas
            AnnouncementHost(
              announcer = announcer,
              modifier =
                Modifier
                  .align(Alignment.BottomCenter)
                  .navigationBarsPadding()
                  .padding(bottom = 88.dp),
            )
          }
        }
      }
    }
  }

  private companion object {
    const val MINUTE_MS = 60_000L
    const val NOTICE_DELAY_MS = 1_500L
  }
}
