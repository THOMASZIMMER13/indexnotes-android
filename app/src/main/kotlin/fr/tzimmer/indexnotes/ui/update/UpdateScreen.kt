package fr.tzimmer.indexnotes.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.BuildConfig
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.data.update.UpdateState
import fr.tzimmer.indexnotes.data.update.release
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import javax.inject.Inject

@HiltViewModel
class UpdateViewModel
  @Inject
  constructor(
    val updates: AppUpdates,
  ) : ViewModel()

/** At the top of the home screen, only while there is an update that the user did not put off. */
@Composable
fun UpdateCard(viewModel: UpdateViewModel = hiltViewModel()) {
  val updates = viewModel.updates
  if (updates.available.not()) return
  val state by updates.state.collectAsStateWithLifecycle()
  val putOff by updates.putOff.collectAsStateWithLifecycle()
  val release = state.release ?: return
  if (release.version == putOff && state is UpdateState.Available) return
  UpdateProgress(updates, state, seeLabel = stringResource(R.string.update_card, release.version), modifier = Modifier.padding(16.dp))
}

/** « Version de l'application », in the settings: the version, and the updates where the app does them itself. */
@Composable
fun UpdateSection(viewModel: UpdateViewModel = hiltViewModel()) {
  val updates = viewModel.updates
  SectionHeader(stringResource(R.string.update_section))
  Text(stringResource(R.string.update_version, BuildConfig.VERSION_NAME), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
  if (updates.available) {
    val state by updates.state.collectAsStateWithLifecycle()
    val automatic by updates.automatic.collectAsStateWithLifecycle()
    val announce = rememberAnnouncer()
    val resources = LocalResources.current
    val version = state.release?.version
    UpdateProgress(
      updates = updates,
      state = state,
      seeLabel = version?.let { stringResource(R.string.update_see, it) }.orEmpty(),
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    if (state is UpdateState.Downloading || state is UpdateState.Installing) {
      Unit
    } else {
      OutlinedButton(
        onClick = {
          announce(resources.getString(R.string.update_checking))
          updates.check()
        },
        enabled = state != UpdateState.Checking,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      ) { Text(stringResource(R.string.update_check)) }
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 72.dp)
          .toggleable(value = automatic, role = Role.Switch) { enabled ->
            updates.setAutomatic(enabled)
            announce(resources.getString(if (enabled) R.string.update_automatic_on else R.string.update_automatic_off))
          }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
        Text(stringResource(R.string.update_automatic), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.update_automatic_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Switch(checked = automatic, onCheckedChange = null)
    }
  }
  HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
}

/** Where the update stands, in words, with the button that goes with it. */
@Composable
private fun UpdateProgress(
  updates: AppUpdates,
  state: UpdateState,
  seeLabel: String,
  modifier: Modifier = Modifier,
) {
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  var reading by remember { mutableStateOf<AppRelease?>(null) }
  val status = statusOf(state)
  // said at each quarter and at each step, not at each percent
  var said by remember { mutableStateOf(stepOf(state)) }
  LaunchedEffect(state) {
    val step = stepOf(state)
    val before = said
    said = step
    if (step != before && status != null) announce(status)
  }

  Column(modifier = modifier.fillMaxWidth()) {
    if (status != null) {
      Text(
        status,
        color = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
      )
    }
    val release = state.release
    when {
      state is UpdateState.Downloading -> {
        TextButton(
          onClick = { updates.cancel() },
          modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.update_cancel)) }
      }

      release != null -> {
        Button(onClick = { reading = release }, modifier = Modifier.heightIn(min = 48.dp)) { Text(seeLabel) }
      }
    }
  }

  reading?.let { release ->
    UpdateDialog(
      release = release,
      mayInstall = updates::mayInstall,
      onInstall = {
        reading = null
        updates.install(release)
      },
      onLater = {
        reading = null
        updates.putOff(release)
        announce(resources.getString(R.string.update_put_off))
      },
      onDismiss = { reading = null },
    )
  }
}

/** What changes enough to be said: the step, and each quarter of the download. */
private fun stepOf(state: UpdateState): String =
  when (state) {
    is UpdateState.Downloading -> "download${state.percent / QUARTER}"
    is UpdateState.Installing -> "install"
    is UpdateState.Failed -> state.problem.name
    is UpdateState.Available, UpdateState.Checking, UpdateState.Idle, UpdateState.UpToDate -> ""
  }

private const val QUARTER = 25

@Composable
private fun statusOf(state: UpdateState): String? =
  when (state) {
    UpdateState.Idle, is UpdateState.Available -> null
    UpdateState.Checking -> stringResource(R.string.update_checking)
    UpdateState.UpToDate -> stringResource(R.string.update_none)
    is UpdateState.Downloading -> stringResource(R.string.update_downloading, state.percent)
    is UpdateState.Installing -> stringResource(R.string.update_installing)
    is UpdateState.Failed -> stringResource(messageOf(state.problem))
  }

private fun messageOf(problem: UpdateProblem): Int =
  when (problem) {
    UpdateProblem.NETWORK -> R.string.update_error_network
    UpdateProblem.NOTHING_PUBLISHED -> R.string.update_error_nothing
    UpdateProblem.NO_SPACE -> R.string.update_error_space
    UpdateProblem.DAMAGED -> R.string.update_error_damaged
    UpdateProblem.NOT_OURS -> R.string.update_error_not_ours
    UpdateProblem.NOT_NEWER -> R.string.update_error_not_newer
    UpdateProblem.REFUSED -> R.string.update_error_refused
  }

/** The news of a version, one line at a time for TalkBack, then « Installer » or « Plus tard ». */
@Composable
fun UpdateDialog(
  release: AppRelease,
  mayInstall: () -> Boolean,
  onInstall: () -> Unit,
  onLater: () -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val announce = rememberAnnouncer()
  var asking by remember { mutableStateOf(false) }
  val allow =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      // this screen gives no answer: the permission itself says it
      asking = false
      if (mayInstall()) onInstall() else announce(resources.getString(R.string.update_not_allowed))
    }

  if (asking) {
    AlertDialog(
      onDismissRequest = { asking = false },
      title = { Text(stringResource(R.string.update_allow_title)) },
      text = { Text(stringResource(R.string.update_allow_text), modifier = Modifier.verticalScroll(rememberScrollState())) },
      confirmButton = {
        TextButton(
          onClick = {
            allow.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
          },
        ) { Text(stringResource(R.string.update_allow_open)) }
      },
      dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
    return
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.update_available, release.version)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        if (release.notes.isNotEmpty()) {
          Text(
            stringResource(R.string.update_new),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
          )
          release.notes.forEach { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
        }
        Text(
          stringResource(R.string.update_size, Formatter.formatShortFileSize(context, release.size)),
          modifier = Modifier.padding(top = 12.dp),
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { if (mayInstall()) onInstall() else asking = true }) { Text(stringResource(R.string.update_install)) }
    },
    dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) } },
  )
}
