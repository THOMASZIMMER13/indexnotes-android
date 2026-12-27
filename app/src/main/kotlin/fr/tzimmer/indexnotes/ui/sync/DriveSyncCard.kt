package fr.tzimmer.indexnotes.ui.sync

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import fr.tzimmer.indexnotes.data.sync.SyncProvider
import fr.tzimmer.indexnotes.data.sync.SyncState
import fr.tzimmer.indexnotes.ui.common.LocalNow
import fr.tzimmer.indexnotes.ui.common.relativeDate
import javax.inject.Inject

@HiltViewModel
class SyncViewModel
  @Inject
  constructor(
    private val manager: DriveSyncManager,
  ) : ViewModel() {
    val state = manager.state

    val provider = manager.provider
    val googleAvailable: Boolean get() = manager.googleAvailable

    fun connect() = manager.connect()

    fun connectWebDav(
      address: String,
      user: String,
      password: String,
      onDone: (String?) -> Unit,
    ) = manager.connectWebDav(address, user, password, onDone)

    fun syncNow() = manager.syncNow(manual = true)

    fun disconnect() = manager.disconnect()

    fun onConsentResult(data: Intent?) = manager.onConsentResult(data)
  }

/** Le texte de l'état, affiché et lu (« Synchronisé il y a 2 minutes », « Hors ligne… »). */
@Composable
fun syncStateText(
  state: SyncState,
  service: String,
): String =
  when (state) {
    SyncState.NotConnected -> {
      stringResource(R.string.sync_not_connected)
    }

    is SyncState.NeedsConsent -> {
      stringResource(R.string.sync_needs_consent, service)
    }

    SyncState.Syncing -> {
      stringResource(R.string.sync_in_progress, service)
    }

    is SyncState.Synced -> {
      if (state.at >
        0
      ) {
        stringResource(R.string.sync_done, service, relativeDate(state.at, LocalNow.current))
      } else {
        stringResource(R.string.sync_connected, service)
      }
    }

    is SyncState.Offline -> {
      stringResource(R.string.sync_offline, service)
    }

    is SyncState.Error -> {
      stringResource(R.string.sync_error, service, state.message)
    }
  }

/**
 * La carte de synchronisation de l'écran principal (Google Drive ou WebDAV) : l'état (région annoncée par TalkBack quand il
 * change) et les boutons utiles à cet état. Le consentement de Google s'ouvre au premier accès.
 */
@Composable
fun DriveSyncCard(
  onOpenLog: () -> Unit,
  viewModel: SyncViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val provider by viewModel.provider.collectAsStateWithLifecycle()
  var signingIn by remember { mutableStateOf(false) }
  if (signingIn) WebDavDialog(onConnect = viewModel::connectWebDav, onDismiss = { signingIn = false })
  val consent =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
      viewModel.onConsentResult(result.data)
    }

  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(
      text = syncStateText(state, stringResource(if (provider == SyncProvider.WEBDAV) R.string.service_webdav else R.string.service_drive)),
      style = MaterialTheme.typography.bodyLarge,
      modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (state != SyncState.NotConnected) {
      Text(
        text = stringResource(if (provider == SyncProvider.WEBDAV) R.string.sync_where_webdav else R.string.sync_where),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.padding(top = 8.dp),
    ) {
      when (val current = state) {
        SyncState.NotConnected -> {
          if (viewModel.googleAvailable) Button(onClick = viewModel::connect) { Text(stringResource(R.string.sync_connect)) }
          OutlinedButton(onClick = { signingIn = true }) { Text(stringResource(R.string.webdav_connect)) }
        }

        is SyncState.NeedsConsent -> {
          Button(onClick = { consent.launch(IntentSenderRequest.Builder(current.intent.intentSender).build()) }) {
            Text(stringResource(R.string.sync_grant))
          }
        }

        SyncState.Syncing -> {}

        else -> {
          Button(onClick = viewModel::syncNow) { Text(stringResource(R.string.sync_now)) }
          OutlinedButton(onClick = viewModel::disconnect) { Text(stringResource(R.string.sync_disconnect)) }
        }
      }
      // toujours là : comprendre une synchronisation qui échoue
      TextButton(onClick = onOpenLog) { Text(stringResource(R.string.log_open)) }
    }
  }
}
