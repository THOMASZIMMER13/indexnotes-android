package fr.tzimmer.indexnotes.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.sync.BackgroundSyncWorker
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val prefs: SyncPreferences,
  ) : ViewModel() {
    private val _background = MutableStateFlow(prefs.backgroundEnabled)
    val background: StateFlow<Boolean> = _background.asStateFlow()

    fun setBackground(enabled: Boolean) {
      prefs.backgroundEnabled = enabled
      _background.value = enabled
      BackgroundSyncWorker.schedule(context, enabled)
    }
  }

/** « Réglages » : pour l'instant, la synchronisation automatique en arrière-plan. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val background by viewModel.background.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val title = stringResource(R.string.settings_title)

  Scaffold(
    modifier = Modifier.semantics { paneTitle = title },
    topBar = {
      TopAppBar(
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
          }
        },
      )
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      // one TalkBack element: the title, the 15-minute interval, then "activé" or "désactivé"
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = background, role = Role.Switch) { enabled ->
              viewModel.setBackground(enabled)
              announce(resources.getString(if (enabled) R.string.settings_background_on else R.string.settings_background_off))
            }.padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
          Text(stringResource(R.string.settings_background), style = MaterialTheme.typography.titleMedium)
          Text(
            stringResource(R.string.settings_background_detail, BackgroundSyncWorker.INTERVAL_MINUTES),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = background, onCheckedChange = null)
      }
      HorizontalDivider()
    }
  }
}
