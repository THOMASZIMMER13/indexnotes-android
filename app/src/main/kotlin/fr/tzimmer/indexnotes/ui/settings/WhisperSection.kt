package fr.tzimmer.indexnotes.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.whisper.ModelState
import fr.tzimmer.indexnotes.data.whisper.WhisperModel
import fr.tzimmer.indexnotes.data.whisper.WhisperModels
import fr.tzimmer.indexnotes.data.whisper.WhisperNative
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class WhisperViewModel
  @Inject
  constructor(
    private val models: WhisperModels,
  ) : ViewModel() {
    val states: StateFlow<Map<WhisperModel, ModelState>> = models.states
    val chosen: StateFlow<WhisperModel?> = models.chosen
    val mobileData: StateFlow<Boolean> = models.mobileData
    val available: Boolean get() = WhisperNative.available

    fun download(model: WhisperModel) = models.download(model)

    fun cancel(model: WhisperModel) = models.cancel(model)

    fun delete(model: WhisperModel) = models.delete(model)

    fun choose(model: WhisperModel) = models.choose(model)

    fun setMobileData(allowed: Boolean) = models.setMobileData(allowed)
  }

/**
 * "Transcription sur le téléphone": the four Whisper models, each read with its size and its
 * state, the one used chosen like a radio button; downloaded on Wi-Fi unless allowed otherwise.
 */
@Composable
fun WhisperSection(viewModel: WhisperViewModel = hiltViewModel()) {
  val states by viewModel.states.collectAsStateWithLifecycle()
  val chosen by viewModel.chosen.collectAsStateWithLifecycle()
  val mobileData by viewModel.mobileData.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val resources = LocalResources.current
  val announce = rememberAnnouncer()

  SectionHeader(stringResource(R.string.whisper_section))
  Text(
    stringResource(if (viewModel.available) R.string.whisper_detail else R.string.whisper_unavailable),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
  if (viewModel.available.not()) {
    HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
    return
  }
  WhisperModel.entries.forEach { model ->
    val state = states[model] ?: ModelState.Absent
    val name = stringResource(labelOf(model))
    val size = Formatter.formatShortFileSize(context, model.bytes)
    val status =
      when (state) {
        ModelState.Absent -> {
          stringResource(R.string.whisper_absent)
        }

        ModelState.Ready -> {
          stringResource(R.string.whisper_ready)
        }

        is ModelState.Downloading -> {
          stringResource(R.string.whisper_downloading, state.percent)
        }

        is ModelState.Failed -> {
          if (state.reason == fr.tzimmer.indexnotes.data.whisper.WhisperModels.WIFI) {
            stringResource(R.string.whisper_wifi_needed)
          } else {
            stringResource(R.string.whisper_failed, state.reason)
          }
        }
      }
    // said once when a download ends, not at each percent
    var lastState by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
      if (lastState is ModelState.Downloading && state !is ModelState.Downloading) {
        announce(resources.getString(R.string.whisper_done, name) + ", " + status)
      }
      lastState = state
    }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = chosen == model, enabled = state == ModelState.Ready, role = Role.RadioButton) {
              viewModel.choose(model)
              announce(resources.getString(R.string.whisper_chosen, name))
            },
      ) {
        RadioButton(selected = chosen == model, onClick = null, enabled = state == ModelState.Ready)
        Column(modifier = Modifier.padding(start = 12.dp)) {
          Text("$name, $size", style = MaterialTheme.typography.titleSmall)
          Text(
            status,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { if (state is ModelState.Downloading) liveRegion = LiveRegionMode.Polite },
          )
        }
      }
      Row {
        when (state) {
          is ModelState.Downloading -> {
            TextButton(onClick = { viewModel.cancel(model) }) { Text(stringResource(R.string.whisper_cancel)) }
          }

          ModelState.Ready -> {
            TextButton(onClick = {
              viewModel.delete(model)
              announce(resources.getString(R.string.whisper_deleted, name))
            }) { Text(stringResource(R.string.whisper_delete)) }
          }

          else -> {
            TextButton(onClick = {
              viewModel.download(model)
              announce(resources.getString(R.string.whisper_started, name))
            }) { Text(stringResource(R.string.whisper_download)) }
          }
        }
      }
    }
  }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .toggleable(value = mobileData, role = Role.Switch) { viewModel.setMobileData(it) }
        .padding(horizontal = 16.dp),
  ) {
    Text(stringResource(R.string.whisper_mobile_data), modifier = Modifier.weight(1f))
    Switch(checked = mobileData, onCheckedChange = null)
  }
  HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
}

private fun labelOf(model: WhisperModel): Int =
  when (model) {
    WhisperModel.TINY -> R.string.whisper_tiny
    WhisperModel.BASE -> R.string.whisper_base
    WhisperModel.SMALL -> R.string.whisper_small
    WhisperModel.LARGE_TURBO -> R.string.whisper_large
  }
