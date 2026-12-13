package fr.tzimmer.indexnotes.ui.log

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import javax.inject.Inject

@HiltViewModel
class LogViewModel
  @Inject
  constructor(
    private val log: AppLog,
  ) : ViewModel() {
    val entries = log.entries

    fun clear() = log.clear()
  }

/**
 * Le journal de l'app : les dernières synchronisations et erreurs, la plus récente d'abord,
 * chaque entrée lue « date, message ». Sert à comprendre une synchronisation qui échoue.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(
  onBack: () -> Unit,
  viewModel: LogViewModel = hiltViewModel(),
) {
  val entries by viewModel.entries.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val title = stringResource(R.string.log_title)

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
        actions = {
          if (entries.isNotEmpty()) {
            TextButton(
              onClick = {
                viewModel.clear()
                announce(resources.getString(R.string.log_cleared))
              },
            ) { Text(stringResource(R.string.log_clear)) }
          }
        },
      )
    },
  ) { padding ->
    LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
      if (entries.isEmpty()) {
        item(key = "empty") { Text(stringResource(R.string.log_empty), modifier = Modifier.padding(16.dp)) }
      }
      items(entries) { entry ->
        Text(
          text = AppLog.format(entry.at) + ", " + entry.message,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
        HorizontalDivider()
      }
    }
  }
}
