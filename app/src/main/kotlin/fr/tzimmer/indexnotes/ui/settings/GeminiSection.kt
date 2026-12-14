package fr.tzimmer.indexnotes.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.ai.GeminiKey
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class GeminiViewModel
  @Inject
  constructor(
    private val key: GeminiKey,
  ) : ViewModel() {
    val present: StateFlow<Boolean> = key.present

    fun save(value: String) = key.set(value)

    fun clear() = key.clear()
  }

/**
 * "Clé Gemini": the user's own key, to transcribe voice notes. Pasted once, kept encrypted on
 * this phone; never used for locked notes.
 */
@Composable
fun GeminiSection(viewModel: GeminiViewModel = hiltViewModel()) {
  val present by viewModel.present.collectAsStateWithLifecycle()
  var typed by remember { mutableStateOf("") }
  val announce = rememberAnnouncer()
  val resources = LocalResources.current

  SectionHeader(stringResource(R.string.gemini_section))
  Text(
    stringResource(if (present) R.string.gemini_present else R.string.gemini_absent),
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
  Text(
    stringResource(R.string.gemini_detail),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
  OutlinedTextField(
    value = typed,
    onValueChange = { typed = it },
    singleLine = true,
    label = { Text(stringResource(R.string.gemini_key)) },
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
  )
  Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
    OutlinedButton(
      enabled = typed.isNotBlank(),
      onClick = {
        viewModel.save(typed)
        typed = ""
        announce(resources.getString(R.string.gemini_saved))
      },
    ) { Text(stringResource(R.string.gemini_save)) }
    if (present) {
      OutlinedButton(
        onClick = {
          viewModel.clear()
          announce(resources.getString(R.string.gemini_cleared))
        },
        modifier = Modifier.padding(start = 8.dp),
      ) { Text(stringResource(R.string.gemini_clear)) }
    }
  }
  HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
}
