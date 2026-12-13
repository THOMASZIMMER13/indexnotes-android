package fr.tzimmer.indexnotes.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.settings.AccessPreferences
import fr.tzimmer.indexnotes.data.settings.AccessSettings
import fr.tzimmer.indexnotes.domain.Verbosity
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.editor.rememberSpeaker
import kotlinx.coroutines.flow.StateFlow
import java.text.NumberFormat
import javax.inject.Inject

@HiltViewModel
class AccessibilityViewModel
  @Inject
  constructor(
    private val prefs: AccessPreferences,
  ) : ViewModel() {
    val settings: StateFlow<AccessSettings> = prefs.settings

    fun setVerbosity(value: Verbosity) = prefs.setVerbosity(value)

    fun setRate(value: Float) = prefs.setSpeechRate(value)

    fun setPitch(value: Float) = prefs.setSpeechPitch(value)
  }

private const val MIN_VOICE = 0.5f
private const val MAX_VOICE = 2f

// 0,5 to 2 by steps of 0,25: six steps between the two ends
private const val VOICE_STEPS = 5

/**
 * "Accessibilité": how much is read for each note of a list, and the speed and pitch of the
 * voice that reads notes aloud, with a button to hear it.
 */
@Composable
fun AccessibilitySection(viewModel: AccessibilityViewModel = hiltViewModel()) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val speaker = rememberSpeaker()
  val sample = stringResource(R.string.speech_sample)

  SectionHeader(stringResource(R.string.access_section))
  Text(
    stringResource(R.string.verbosity_title),
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  )
  Column(modifier = Modifier.selectableGroup()) {
    listOf(
      Verbosity.DETAILED to R.string.verbosity_detailed,
      Verbosity.NORMAL to R.string.verbosity_normal,
      Verbosity.BRIEF to R.string.verbosity_brief,
    ).forEach { (value, label) ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = settings.verbosity == value, role = Role.RadioButton) { viewModel.setVerbosity(value) }
            .padding(horizontal = 16.dp),
      ) {
        RadioButton(selected = settings.verbosity == value, onClick = null)
        Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
      }
    }
  }

  VoiceSlider(stringResource(R.string.speech_rate), settings.speechRate, viewModel::setRate)
  VoiceSlider(stringResource(R.string.speech_pitch), settings.speechPitch, viewModel::setPitch)
  OutlinedButton(
    onClick = { speaker.speak(listOf(sample)) },
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  ) { Text(stringResource(R.string.speech_test)) }
  HorizontalDivider()
}

/** A slider read "Vitesse de la voix, 1,25 fois la normale"; volume keys move it by a step. */
@Composable
private fun VoiceSlider(
  label: String,
  value: Float,
  onChange: (Float) -> Unit,
) {
  val spoken = stringResource(R.string.speech_value, NumberFormat.getNumberInstance().format(value))
  Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
    Text(label, style = MaterialTheme.typography.titleMedium)
    Text(spoken, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(
      value = value,
      onValueChange = onChange,
      valueRange = MIN_VOICE..MAX_VOICE,
      steps = VOICE_STEPS,
      modifier =
        Modifier.fillMaxWidth().semantics {
          contentDescription = label
          stateDescription = spoken
        },
    )
  }
}
