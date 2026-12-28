package fr.tzimmer.indexnotes.ui.about

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.apps.OtherAppState
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.named
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.update.UpdateSection
import fr.tzimmer.indexnotes.ui.update.messageOf
import fr.tzimmer.indexnotes.ui.update.rememberInstallPermission
import javax.inject.Inject

private const val CODE = "https://github.com/THOMASZIMMER13/indexnotes-android"

@HiltViewModel
class AboutViewModel
  @Inject
  constructor(
    val apps: OtherApps,
  ) : ViewModel()

/** « À propos », at the end of the settings: the version, the licence, then the other apps of the author. */
@Composable
fun AboutSection(viewModel: AboutViewModel = hiltViewModel()) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val announce = rememberAnnouncer()
  val open: (String) -> Unit = { page -> if (openPage(context, page).not()) announce(resources.getString(R.string.about_no_browser)) }

  SectionHeader(stringResource(R.string.about_section))
  UpdateSection()
  Text(stringResource(R.string.about_licence), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
  OutlinedButton(onClick = { open(CODE) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(stringResource(R.string.about_code))
  }
  OtherAppsSection(viewModel.apps, open)
}

private fun openPage(
  context: Context,
  page: String,
): Boolean =
  try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
    true
  } catch (_: ActivityNotFoundException) {
    false
  }

/** Two TalkBack stops for each app: what it is and where it stands, then its button. */
@Composable
fun OtherAppsSection(
  apps: OtherApps,
  onOpenPage: (String) -> Unit,
) {
  val states by apps.states.collectAsStateWithLifecycle()
  // back from the app installed, or from the settings of Android
  LifecycleResumeEffect(apps) {
    apps.refresh()
    onPauseOrDispose { }
  }
  val busy = states.values.any { it is OtherAppState.Downloading || it == OtherAppState.Looking }

  SectionHeader(stringResource(R.string.other_apps_section))
  Text(
    stringResource(R.string.other_apps_detail),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
  OtherApp.entries.forEach { app ->
    OtherAppRow(app, states[app] ?: OtherAppState.Absent, busy, apps, onOpenPage)
  }
}

@Composable
private fun OtherAppRow(
  app: OtherApp,
  state: OtherAppState,
  busy: Boolean,
  apps: OtherApps,
  onOpenPage: (String) -> Unit,
) {
  val context = LocalContext.current
  val announce = rememberAnnouncer()
  val whenAllowed = rememberInstallPermission(apps::mayInstall)
  val status = statusOf(app, state)
  // said at each quarter and at each step, not at each percent
  var said by remember { mutableStateOf(stepOf(state)) }
  LaunchedEffect(state) {
    val step = stepOf(state)
    val before = said
    said = step
    if (step != before && step != null && status != null) announce(status)
  }

  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }) {
      Text(app.label, style = MaterialTheme.typography.titleMedium)
      Text(stringResource(descriptionOf(app)))
      if (status != null) {
        Text(
          status,
          color = if (state is OtherAppState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    when (state) {
      OtherAppState.Installed -> {
        AppButton(stringResource(R.string.other_app_open), app) {
          context.packageManager.getLaunchIntentForPackage(app.packageName)?.let { context.startActivity(it) } ?: apps.refresh()
        }
      }

      is OtherAppState.Downloading, OtherAppState.Looking -> {
        AppButton(stringResource(R.string.update_cancel), app) { apps.cancel() }
      }

      OtherAppState.Unsupported -> {
        Unit
      }

      OtherAppState.Absent, OtherAppState.Installing, is OtherAppState.Found, is OtherAppState.Failed -> {
        if (apps.installsThem) {
          AppButton(stringResource(R.string.update_install), app, enabled = busy.not()) { apps.look(app) }
        }
        if (apps.installsThem.not() || state is OtherAppState.Failed) {
          AppButton(stringResource(R.string.other_app_page), app) { onOpenPage(app.page) }
        }
      }
    }
  }

  if (state is OtherAppState.Found) {
    AlertDialog(
      onDismissRequest = { apps.giveUp(app) },
      title = { Text(stringResource(R.string.other_app_question, app.label)) },
      text = { Text(stringResource(R.string.other_app_size, Formatter.formatShortFileSize(context, state.size))) },
      confirmButton = {
        TextButton(onClick = { whenAllowed { apps.install(app) } }) { Text(stringResource(R.string.update_install)) }
      },
      dismissButton = { TextButton(onClick = { apps.giveUp(app) }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }
}

@Composable
private fun AppButton(
  label: String,
  app: OtherApp,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  OutlinedButton(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.heightIn(min = 48.dp).named(label, app.label),
  ) { Text(label) }
}

private fun descriptionOf(app: OtherApp): Int =
  when (app) {
    OtherApp.XFILES -> R.string.other_app_xfiles
    OtherApp.LISIO -> R.string.other_app_lisio
    OtherApp.JELLYACCESS -> R.string.other_app_jellyaccess
  }

@Composable
private fun statusOf(
  app: OtherApp,
  state: OtherAppState,
): String? =
  when (state) {
    OtherAppState.Absent, is OtherAppState.Found -> null
    OtherAppState.Installed -> stringResource(R.string.other_app_is_here)
    OtherAppState.Unsupported -> stringResource(R.string.other_app_unsupported)
    OtherAppState.Looking -> stringResource(R.string.other_app_looking, app.label)
    is OtherAppState.Downloading -> stringResource(R.string.other_app_downloading, app.label, state.percent)
    OtherAppState.Installing -> stringResource(R.string.other_app_confirm, app.label)
    is OtherAppState.Failed -> stringResource(messageOf(state.problem))
  }

/** What changes enough to be said; null: nothing to say. */
private fun stepOf(state: OtherAppState): String? =
  when (state) {
    is OtherAppState.Downloading -> "download${state.percent / QUARTER}"

    OtherAppState.Installing -> "install"

    OtherAppState.Looking -> "look"

    is OtherAppState.Failed -> state.problem.name

    // installed: said once, when Android answers
    OtherAppState.Absent, OtherAppState.Installed, OtherAppState.Unsupported, is OtherAppState.Found -> null
  }

private const val QUARTER = 25
