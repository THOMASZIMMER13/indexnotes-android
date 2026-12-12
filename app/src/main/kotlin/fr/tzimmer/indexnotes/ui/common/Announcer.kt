package fr.tzimmer.indexnotes.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Les messages de l'app (note déplacée, tri changé, synchronisation terminée, erreur réseau…),
 * d'où qu'ils viennent, écrans comme synchronisation en arrière-plan. Ils s'affichent dans une
 * Snackbar, qu'Android et TalkBack annoncent d'eux-mêmes (région « polie ») : c'est ce qui
 * remplace View.announceForAccessibility, déprécié depuis Android 16.
 */
@Singleton
class Announcer
  @Inject
  constructor() {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = MAX_PENDING)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun announce(text: String) {
      _messages.tryEmit(text)
    }

    private companion object {
      const val MAX_PENDING = 8
    }
  }

/** L'annonceur de l'app, fourni par l'activité. */
val LocalAnnouncer = staticCompositionLocalOf<Announcer?> { null }

/** Une annonce ponctuelle, qui ne vole pas le focus de TalkBack. */
@Composable
fun rememberAnnouncer(): (String) -> Unit {
  val announcer = LocalAnnouncer.current
  return remember(announcer) { { text -> announcer?.announce(text) } }
}

/**
 * L'endroit où les messages s'affichent : un message à la fois, le plus récent remplace le
 * précédent (on n'attend pas la fin d'un message dépassé).
 */
@Composable
fun AnnouncementHost(
  announcer: Announcer,
  modifier: Modifier = Modifier,
) {
  val state = remember { SnackbarHostState() }
  LaunchedEffect(announcer) {
    announcer.messages.collect { message ->
      state.currentSnackbarData?.dismiss()
      launch { state.showSnackbar(message, duration = SnackbarDuration.Short) }
    }
  }
  SnackbarHost(hostState = state, modifier = modifier)
}
