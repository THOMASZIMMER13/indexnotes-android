package fr.tzimmer.indexnotes.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.settings.AccessSettings
import fr.tzimmer.indexnotes.domain.Command
import fr.tzimmer.indexnotes.domain.rankByLabel

/** The accessibility settings, for the screens: verbosity of the lists, voice speed and pitch. */
val LocalAccess = staticCompositionLocalOf { AccessSettings() }

/** The label of a command, as the palette shows and TalkBack reads it. */
@Composable
fun commandLabel(command: Command): String =
  stringResource(
    when (command) {
      Command.NEW_NOTE -> R.string.command_new_note
      Command.ALL_NOTES -> R.string.all_notes
      Command.TASKS -> R.string.tasks_title
      Command.HOME -> R.string.command_home
      Command.SETTINGS -> R.string.settings_title
      Command.TRASH -> R.string.trash_title
      Command.LOG -> R.string.command_log
      Command.PALETTE -> R.string.command_palette
    },
  )

/**
 * The command palette (Ctrl+K, or "Commandes" in the menu): type a few letters, the list below
 * keeps the matching commands, Enter runs the first one. Each command is read with its shortcut.
 */
@Composable
fun CommandPalette(
  onRun: (Command) -> Unit,
  onDismiss: () -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val commands = Command.entries.filter { it != Command.PALETTE }
  val labels = commands.associateWith { commandLabel(it) }
  val shown = rankByLabel(commands, query) { labels.getValue(it) }
  val focus = remember { FocusRequester() }
  val shortcutWord = stringResource(R.string.command_shortcut)
  LaunchedEffect(Unit) { focus.requestFocus() }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.command_palette)) },
    text = {
      Column {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          singleLine = true,
          label = { Text(stringResource(R.string.command_search)) },
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
          keyboardActions = KeyboardActions(onGo = { shown.firstOrNull()?.let(onRun) }),
          modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Text(
          pluralStringResource(R.plurals.command_count, shown.size, shown.size),
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          shown.forEach { command ->
            val label = labels.getValue(command)
            val description = command.shortcut?.let { "$label, $shortcutWord $it" } ?: label
            TextButton(
              onClick = { onRun(command) },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = description },
            ) {
              Row(modifier = Modifier.fillMaxWidth()) {
                Text(label, modifier = Modifier.weight(1f))
                command.shortcut?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
              }
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
