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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.crypto.AutoLock
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class SecurityViewModel
  @Inject
  constructor(
    private val autoLock: AutoLock,
  ) : ViewModel() {
    val delay: StateFlow<Int> = autoLock.delayMinutes

    fun setDelay(minutes: Int) = autoLock.setDelay(minutes)
  }

/** "Sécurité": when open locked notes ask for the fingerprint again. */
@Composable
fun SecuritySection(viewModel: SecurityViewModel = hiltViewModel()) {
  val delay by viewModel.delay.collectAsStateWithLifecycle()

  SectionHeader(stringResource(R.string.security_section))
  Text(
    stringResource(R.string.autolock_title),
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
  )
  Column(modifier = Modifier.selectableGroup()) {
    AutoLock.CHOICES.forEach { minutes ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = delay == minutes, role = Role.RadioButton) { viewModel.setDelay(minutes) }
            .padding(horizontal = 16.dp),
      ) {
        RadioButton(selected = delay == minutes, onClick = null)
        Text(
          if (minutes == 0) stringResource(R.string.autolock_now) else pluralStringResource(R.plurals.autolock_after, minutes, minutes),
          modifier = Modifier.padding(start = 12.dp),
        )
      }
    }
  }
  Text(
    stringResource(R.string.secure_screen_note),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(16.dp),
  )
  HorizontalDivider()
}
