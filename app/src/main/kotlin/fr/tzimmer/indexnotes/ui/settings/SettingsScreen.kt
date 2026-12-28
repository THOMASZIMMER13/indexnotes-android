package fr.tzimmer.indexnotes.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.backup.AutoBackup
import fr.tzimmer.indexnotes.data.backup.AutoBackupState
import fr.tzimmer.indexnotes.data.crypto.NoteVault
import fr.tzimmer.indexnotes.data.crypto.VaultStatus
import fr.tzimmer.indexnotes.data.reminders.ReminderScheduler
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.BackgroundSyncWorker
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.ui.common.BackupPasswordDialog
import fr.tzimmer.indexnotes.ui.common.NoScreenLockDialog
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.TextInputDialog
import fr.tzimmer.indexnotes.ui.common.authenticate
import fr.tzimmer.indexnotes.ui.common.findFragmentActivity
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.common.reminderText
import fr.tzimmer.indexnotes.ui.update.UpdateSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val prefs: SyncPreferences,
    private val vault: NoteVault,
    private val repository: NotesRepository,
    private val sync: DriveSyncManager,
    private val autoBackup: AutoBackup,
    private val reminders: ReminderScheduler,
  ) : ViewModel() {
    val backupState: StateFlow<AutoBackupState> = autoBackup.state

    val remindersHere: StateFlow<Boolean> = reminders.enabled

    fun setRemindersHere(enabled: Boolean) = reminders.setEnabled(enabled)

    fun setBackupFolder(tree: Uri) = autoBackup.setFolder(tree)

    fun setBackupEnabled(enabled: Boolean) = autoBackup.setEnabled(enabled)

    fun setBackupPassword(password: String) = autoBackup.setPassword(password)

    fun checkIntegrity() = sync.checkIntegrity()

    private val _format2 = MutableStateFlow(prefs.writeFormat2)
    val format2: StateFlow<Boolean> = _format2.asStateFlow()

    fun setFormat2(enabled: Boolean) {
      _format2.value = enabled
      sync.setFormat2(enabled)
    }

    fun backupNow(onDone: (String?) -> Unit) {
      viewModelScope.launch { onDone(autoBackup.backupNow()) }
    }

    private val _background = MutableStateFlow(prefs.backgroundEnabled)
    val background: StateFlow<Boolean> = _background.asStateFlow()

    val vaultStatus: StateFlow<VaultStatus> = vault.status
    val waiting: StateFlow<Int> = vault.waiting

    fun setBackground(enabled: Boolean) {
      prefs.backgroundEnabled = enabled
      _background.value = enabled
      BackgroundSyncWorker.schedule(context, enabled)
    }

    /** Sets up the encryption; [onDone] receives the recovery code to note. */
    fun createVault(onDone: (String) -> Unit) {
      viewModelScope.launch {
        val code = withContext(Dispatchers.Default) { vault.create() }
        afterKey()
        onDone(code)
      }
    }

    /** The recovery code typed on this device; [onDone] receives whether it was right. */
    fun unlock(
      code: String,
      onDone: (Boolean) -> Unit,
    ) {
      viewModelScope.launch {
        val ok = withContext(Dispatchers.Default) { vault.unlock(code) }
        if (ok) afterKey()
        onDone(ok)
      }
    }

    fun recoveryCode(): String? = vault.recoveryCode()

    // every locked note is sent again, encrypted, replacing its earlier readable copy on Drive
    private suspend fun afterKey() {
      repository.markLockedForUpload()
      sync.syncNow()
    }
  }

/** "Documents/IndexNotes": the folder as the user knows it, from its tree address. */
private fun folderLabel(tree: Uri): String = Uri.decode(tree.lastPathSegment.orEmpty()).substringAfter(':').ifBlank { tree.toString() }

/** "A B C D, E F G H…": a code read character by character by TalkBack. */
private fun spelled(code: String): String = code.split('-').joinToString(", ") { it.toList().joinToString(" ") }

/** « Réglages » : synchronisation en arrière-plan et chiffrement des notes verrouillées. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  viewModel: SettingsViewModel = hiltViewModel(),
) {
  val background by viewModel.background.collectAsStateWithLifecycle()
  val remindersHere by viewModel.remindersHere.collectAsStateWithLifecycle()
  val format2 by viewModel.format2.collectAsStateWithLifecycle()
  val status by viewModel.vaultStatus.collectAsStateWithLifecycle()
  val waiting by viewModel.waiting.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val context = LocalContext.current
  val title = stringResource(R.string.settings_title)
  var shownCode by remember { mutableStateOf<String?>(null) }
  var typingCode by remember { mutableStateOf(false) }
  var confirmCreate by remember { mutableStateOf(false) }
  var noScreenLock by remember { mutableStateOf(false) }
  var askingBackupPassword by remember { mutableStateOf(false) }
  val backupState by viewModel.backupState.collectAsStateWithLifecycle()
  val pickFolder =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
      if (tree == null) return@rememberLauncherForActivityResult
      viewModel.setBackupFolder(tree)
      announce(resources.getString(R.string.auto_backup_folder_set))
    }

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
    Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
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

      OutlinedButton(
        onClick = { viewModel.checkIntegrity() },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      ) { Text(stringResource(R.string.integrity_check)) }
      Text(
        stringResource(R.string.integrity_detail),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
      )
      HorizontalDivider()

      // one TalkBack element: the title, the warning, then "activé" or "désactivé"
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = format2, role = Role.Switch) { enabled ->
              viewModel.setFormat2(enabled)
              announce(resources.getString(if (enabled) R.string.format2_on else R.string.format2_off))
            }.padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
          Text(stringResource(R.string.format2_title), style = MaterialTheme.typography.titleMedium)
          Text(stringResource(R.string.format2_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = format2, onCheckedChange = null)
      }
      HorizontalDivider()

      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = remindersHere, role = Role.Switch) { viewModel.setRemindersHere(it) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
          Text(stringResource(R.string.reminders_here), style = MaterialTheme.typography.titleMedium)
          Text(stringResource(R.string.reminders_here_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = remindersHere, onCheckedChange = null)
      }
      HorizontalDivider()

      UpdateSection()

      AccessibilitySection()

      SecuritySection()

      WhisperSection()

      GeminiSection()

      SectionHeader(stringResource(R.string.vault_section))
      Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
          stringResource(
            when (status) {
              VaultStatus.NONE -> R.string.vault_none
              VaultStatus.READY -> R.string.vault_ready
              VaultStatus.NEEDS_CODE -> R.string.vault_needs_code
            },
          ),
          modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (waiting > 0) {
          Text(
            pluralStringResource(R.plurals.vault_waiting, waiting, waiting),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        when (status) {
          VaultStatus.NONE -> {
            Button(onClick = { confirmCreate = true }, modifier = Modifier.padding(top = 12.dp)) {
              Text(stringResource(R.string.vault_create))
            }
          }

          VaultStatus.NEEDS_CODE -> {
            Button(onClick = { typingCode = true }, modifier = Modifier.padding(top = 12.dp)) {
              Text(stringResource(R.string.vault_enter_code))
            }
          }

          VaultStatus.READY -> {
            OutlinedButton(
              modifier = Modifier.padding(top = 12.dp),
              onClick = {
                val activity = context.findFragmentActivity() ?: return@OutlinedButton
                authenticate(
                  activity = activity,
                  title = resources.getString(R.string.vault_show_code),
                  onSuccess = { shownCode = viewModel.recoveryCode() },
                  onFailure = { message -> announce(message) },
                  onNoScreenLock = { noScreenLock = true },
                )
              },
            ) { Text(stringResource(R.string.vault_show_code)) }
          }
        }
      }

      SectionHeader(stringResource(R.string.auto_backup_section))
      val folder = backupState.folder
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = backupState.enabled && folder != null, enabled = folder != null, role = Role.Switch) { enabled ->
              viewModel.setBackupEnabled(enabled)
              announce(resources.getString(if (enabled) R.string.auto_backup_on else R.string.auto_backup_off))
            }.padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
          Text(stringResource(R.string.auto_backup_switch), style = MaterialTheme.typography.titleMedium)
          Text(
            stringResource(R.string.auto_backup_detail, AutoBackup.KEEP),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = backupState.enabled && folder != null, onCheckedChange = null, enabled = folder != null)
      }
      Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
          if (folder == null) {
            stringResource(R.string.auto_backup_no_folder)
          } else {
            stringResource(R.string.auto_backup_folder, folderLabel(folder))
          },
        )
        Text(
          backupState.lastAt?.let { stringResource(R.string.auto_backup_last, reminderText(context, it)) }
            ?: stringResource(R.string.auto_backup_never),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
        backupState.lastError?.let {
          Text(
            stringResource(R.string.auto_backup_error, it),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 4.dp),
          )
        }
        Text(
          stringResource(if (backupState.protected) R.string.auto_backup_protected else R.string.auto_backup_readable),
          color = if (backupState.protected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(top = 4.dp),
        )
        OutlinedButton(onClick = { askingBackupPassword = true }, modifier = Modifier.padding(top = 12.dp)) {
          Text(stringResource(if (backupState.protected) R.string.auto_backup_password_change else R.string.auto_backup_password_set))
        }
        OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.padding(top = 12.dp)) {
          Text(stringResource(if (folder == null) R.string.auto_backup_pick else R.string.auto_backup_change))
        }
        if (folder != null) {
          OutlinedButton(
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            onClick = {
              announce(resources.getString(R.string.auto_backup_running))
              viewModel.backupNow { error ->
                announce(
                  if (error == null) {
                    resources.getString(R.string.auto_backup_done)
                  } else {
                    resources.getString(R.string.auto_backup_error, error)
                  },
                )
              }
            },
          ) { Text(stringResource(R.string.auto_backup_now)) }
        }
      }
    }
  }

  if (noScreenLock) NoScreenLockDialog(onUseCode = null, onDismiss = { noScreenLock = false })

  if (askingBackupPassword) {
    BackupPasswordDialog(
      forExport = true,
      wrongBefore = false,
      onConfirm = { password ->
        askingBackupPassword = false
        viewModel.setBackupPassword(password)
        announce(resources.getString(if (password.isEmpty()) R.string.auto_backup_password_removed else R.string.auto_backup_password_done))
      },
      onDismiss = { askingBackupPassword = false },
    )
  }

  if (confirmCreate) {
    AlertDialog(
      onDismissRequest = { confirmCreate = false },
      title = { Text(stringResource(R.string.vault_create)) },
      text = { Text(stringResource(R.string.vault_create_text)) },
      confirmButton = {
        TextButton(
          onClick = {
            confirmCreate = false
            announce(resources.getString(R.string.vault_creating))
            viewModel.createVault { code -> shownCode = code }
          },
        ) { Text(stringResource(R.string.action_create)) }
      },
      dismissButton = { TextButton(onClick = { confirmCreate = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }

  shownCode?.let { code ->
    AlertDialog(
      onDismissRequest = {},
      title = { Text(stringResource(R.string.vault_code_title)) },
      text = {
        Column {
          Text(stringResource(R.string.vault_code_text))
          Text(
            code,
            style = MaterialTheme.typography.titleLarge,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(vertical = 16.dp).semantics { contentDescription = spelled(code) },
          )
          OutlinedButton(
            modifier = Modifier.heightIn(min = 48.dp),
            onClick = {
              val clipboard = context.getSystemService(ClipboardManager::class.java)
              clipboard.setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.vault_code_title), code))
              announce(resources.getString(R.string.vault_code_copied))
            },
          ) { Text(stringResource(R.string.vault_copy_code)) }
        }
      },
      confirmButton = { TextButton(onClick = { shownCode = null }) { Text(stringResource(R.string.vault_code_saved)) } },
    )
  }

  if (typingCode) {
    TextInputDialog(
      title = stringResource(R.string.vault_enter_code),
      label = stringResource(R.string.vault_code_title),
      initial = "",
      confirmLabel = stringResource(R.string.action_ok),
      onConfirm = { code ->
        typingCode = false
        announce(resources.getString(R.string.vault_checking))
        viewModel.unlock(code) { ok -> announce(resources.getString(if (ok) R.string.vault_unlocked else R.string.vault_wrong_code)) }
      },
      onDismiss = { typingCode = false },
    )
  }
}
