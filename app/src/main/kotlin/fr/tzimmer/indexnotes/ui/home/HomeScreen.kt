package fr.tzimmer.indexnotes.ui.home

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.sync.DrivePermission
import fr.tzimmer.indexnotes.data.sync.Share
import fr.tzimmer.indexnotes.domain.FolderNode
import fr.tzimmer.indexnotes.domain.SearchFilters
import fr.tzimmer.indexnotes.domain.driveFileId
import fr.tzimmer.indexnotes.domain.folderWithDescendants
import fr.tzimmer.indexnotes.ui.common.BackupPasswordDialog
import fr.tzimmer.indexnotes.ui.common.BottomSearchBar
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.FolderPickerDialog
import fr.tzimmer.indexnotes.ui.common.NoteRow
import fr.tzimmer.indexnotes.ui.common.SearchFiltersDialog
import fr.tzimmer.indexnotes.ui.common.SectionHeader
import fr.tzimmer.indexnotes.ui.common.TagChips
import fr.tzimmer.indexnotes.ui.common.TextInputDialog
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.common.resultCountText
import fr.tzimmer.indexnotes.ui.sync.DriveSyncCard
import fr.tzimmer.indexnotes.ui.update.UpdateCard

/** Ce que l'écran demande à l'utilisateur : nom d'un dossier, confirmation, destination. */
private sealed interface HomeDialog {
  data class NewFolder(
    val parent: FolderNode?,
  ) : HomeDialog

  data class Rename(
    val node: FolderNode,
  ) : HomeDialog

  data class Delete(
    val node: FolderNode,
  ) : HomeDialog

  data class Move(
    val node: FolderNode,
  ) : HomeDialog

  data class DeleteNote(
    val noteId: String,
  ) : HomeDialog

  data class ShareFolder(
    val node: FolderNode,
  ) : HomeDialog

  data class EndShare(
    val share: Share,
    val name: String,
  ) : HomeDialog

  data object OpenShared : HomeDialog

  data class ManageAccess(
    val share: Share,
    val name: String,
  ) : HomeDialog

  data class RemoveAccess(
    val share: Share,
    val name: String,
    val person: DrivePermission,
  ) : HomeDialog
}

/**
 * L'écran principal, comme Notes d'iOS : « Modifier » et « Nouveau dossier » en haut, puis
 * « Toutes les notes », les dossiers (avec sous-dossiers) et les dossiers partagés ; en bas,
 * la recherche et « Nouvelle note ». Pendant une recherche, la liste montre les notes trouvées.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
  onOpenFolder: (String?) -> Unit,
  onOpenNote: (String) -> Unit,
  onOpenTrash: () -> Unit,
  onOpenLog: () -> Unit,
  onOpenSettings: () -> Unit = {},
  onOpenTasks: () -> Unit = {},
  onOpenPalette: () -> Unit = {},
  viewModel: HomeViewModel = hiltViewModel(),
) {
  val trashCount by viewModel.trashCount.collectAsStateWithLifecycle()
  val tree by viewModel.tree.collectAsStateWithLifecycle()
  val totalNotes by viewModel.totalNotes.collectAsStateWithLifecycle()
  val query by viewModel.query.collectAsStateWithLifecycle()
  val results by viewModel.searchResults.collectAsStateWithLifecycle()
  val snippets by viewModel.snippets.collectAsStateWithLifecycle()
  val openTasks by viewModel.openTaskCount.collectAsStateWithLifecycle()
  val editMode by viewModel.editMode.collectAsStateWithLifecycle()
  var dialog by remember { mutableStateOf<HomeDialog?>(null) }
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val title = stringResource(R.string.home_title)
  val untitled = stringResource(R.string.untitled_note)
  var menu by remember { mutableStateOf(false) }
  val shares by viewModel.shares.collectAsStateWithLifecycle()
  val canShare by viewModel.canShare.collectAsStateWithLifecycle()
  val filters by viewModel.filters.collectAsStateWithLifecycle()
  val tags by viewModel.tags.collectAsStateWithLifecycle()
  var filtering by remember { mutableStateOf(false) }
  // a tag was tapped: the number of notes shown is said once the list is updated
  var announceCount by remember { mutableStateOf(false) }
  val onTag: (String) -> Unit = { tag ->
    viewModel.toggleTag(tag)
    announceCount = true
  }
  val context = LocalContext.current
  val linkInvalid = stringResource(R.string.share_bad_link)
  val openPicker: (String) -> Unit = { fileId ->
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHARE_PAGE + "#file=" + fileId)))
  }
  val sendInvitation: (String) -> Unit = { fileId ->
    val send =
      Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, resources.getString(R.string.share_invitation, "$SHARE_PAGE#file=$fileId"))
    context.startActivity(Intent.createChooser(send, resources.getString(R.string.share_send)))
  }

  // la sauvegarde complète en ZIP, et sa restauration (fusion sans doublons), via le sélecteur de fichiers
  // the password of the backup being written (empty: not encrypted), or of the one being read
  var backupPassword by remember { mutableStateOf<String?>(null) }
  var askingExportPassword by remember { mutableStateOf(false) }
  var restoreAsking by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }
  val onExported: (Int?) -> Unit = { count ->
    announce(
      if (count == null) {
        resources.getString(R.string.backup_failed)
      } else {
        resources.getQuantityString(R.plurals.backup_done, count, count)
      },
    )
  }
  val exportBackup =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      if (uri != null) viewModel.exportBackup(uri, untitled, null, onExported)
    }
  val exportEncrypted =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
      val password = backupPassword
      backupPassword = null
      if (uri != null && password != null) viewModel.exportBackup(uri, untitled, password, onExported)
    }
  val restore: (Uri, String?) -> Unit = { uri, password ->
    viewModel.importBackup(uri, password) { result ->
      when (result) {
        is RestoreResult.Done -> {
          val plan = result.plan
          announce(
            resources.getString(R.string.restore_done, plan.foldersAdded, plan.notesAdded, plan.notesUpdated, plan.duplicatesSkipped),
          )
        }

        RestoreResult.NeedsPassword -> {
          restoreAsking = uri to false
        }

        RestoreResult.WrongPassword -> {
          announce(resources.getString(R.string.backup_password_wrong))
          restoreAsking = uri to true
        }

        RestoreResult.Failed -> {
          announce(resources.getString(R.string.restore_failed))
        }
      }
    }
  }
  val importBackup =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) restore(uri, null)
    }

  // notes from other apps: Markdown, text, HTML, a Google Keep Takeout, or a ZIP of them
  val importFolder =
    stringResource(
      R.string.import_folder,
      java.text.DateFormat
        .getDateInstance(java.text.DateFormat.LONG)
        .format(java.util.Date()),
    )
  val importNotes =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isEmpty()) return@rememberLauncherForActivityResult
      announce(resources.getString(R.string.import_running))
      viewModel.importNotes(uris, importFolder) { summary ->
        announce(
          when {
            summary == null -> resources.getString(R.string.import_failed)
            summary.imported == 0 -> resources.getString(R.string.import_nothing, summary.duplicates, summary.unreadable)
            else -> resources.getString(R.string.import_done, summary.imported, importFolder, summary.duplicates, summary.unreadable)
          },
        )
      }
    }

  Scaffold(
    modifier = Modifier.semantics { paneTitle = title },
    topBar = {
      TopAppBar(
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        navigationIcon = {
          TextButton(
            onClick = {
              viewModel.toggleEditMode()
              announce(resources.getString(if (editMode) R.string.edit_mode_off else R.string.edit_mode_on))
            },
          ) { Text(stringResource(if (editMode) R.string.action_done else R.string.action_edit)) }
        },
        actions = {
          IconButton(onClick = { dialog = HomeDialog.NewFolder(parent = null) }) {
            Icon(Icons.Filled.CreateNewFolder, contentDescription = stringResource(R.string.action_new_folder))
          }
          IconButton(onClick = { menu = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
          }
          DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.command_palette)) },
              onClick = {
                menu = false
                onOpenPalette()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.settings_title)) },
              onClick = {
                menu = false
                onOpenSettings()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.import_notes)) },
              onClick = {
                menu = false
                importNotes.launch(arrayOf("*/*"))
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.backup_export)) },
              onClick = {
                menu = false
                askingExportPassword = true
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.backup_restore)) },
              onClick = {
                menu = false
                importBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
              },
            )
          }
        },
      )
    },
    bottomBar = {
      BottomSearchBar(
        query = query,
        onQueryChange = viewModel::setQuery,
        onNewNote = { viewModel.createNote(onOpenNote) },
        filtersActive = filters != SearchFilters(),
        onFilters = { filtering = true },
      )
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      // not in the list: its first item, empty until an update is found, would be scrolled past
      // and never shown
      if (results == null) UpdateCard()
      LazyColumn(
        modifier =
          Modifier
            .weight(1f)
            .fillMaxWidth()
            .semantics { traversalIndex = 0f },
      ) {
        val found = results
        if (found != null) {
          if (tags.isNotEmpty()) {
            item(key = "tag_chips_search") {
              TagChips(tags = tags, selected = filters.tag, onToggle = onTag, modifier = Modifier.padding(top = 8.dp))
            }
          }
          item(key = "search_count") {
            Text(
              text =
                if (found.isEmpty()) {
                  stringResource(R.string.search_none)
                } else {
                  pluralStringResource(R.plurals.search_results, found.size, found.size)
                },
              style = MaterialTheme.typography.titleSmall,
              modifier =
                Modifier
                  .fillMaxWidth()
                  .padding(16.dp)
                  // typed words: the count is read as it changes (a tag says it on its own)
                  .semantics { if (query.isNotBlank()) liveRegion = LiveRegionMode.Polite },
            )
          }
          items(found, key = { it.id }) { note ->
            val pinLabel = stringResource(if (note.pinned) R.string.action_unpin else R.string.action_pin)
            val deleteLabel = stringResource(R.string.action_delete)
            NoteRow(
              note = note,
              onOpen = { onOpenNote(note.id) },
              match = snippets[note.id],
              actions =
                listOf(
                  CustomAccessibilityAction(pinLabel) {
                    viewModel.setPinned(note.id, note.pinned.not())
                    announce(resources.getString(if (note.pinned) R.string.note_unpinned else R.string.note_pinned))
                    true
                  },
                  CustomAccessibilityAction(deleteLabel) {
                    dialog = HomeDialog.DeleteNote(note.id)
                    true
                  },
                ),
            )
          }
          return@LazyColumn
        }

        item(key = "all_notes") {
          NavigationRow(
            icon = { Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null) },
            label = stringResource(R.string.all_notes),
            count = pluralStringResource(R.plurals.note_count, totalNotes, totalNotes),
            onClick = { onOpenFolder(null) },
          )
        }

        item(key = "tasks") {
          NavigationRow(
            icon = { Icon(Icons.Filled.Checklist, contentDescription = null) },
            label = stringResource(R.string.tasks_title),
            count = pluralStringResource(R.plurals.tasks_open, openTasks, openTasks),
            onClick = onOpenTasks,
          )
        }

        item(key = "section_folders") { SectionHeader(stringResource(R.string.section_folders)) }
        if (tree.isEmpty()) {
          item(key = "folders_empty") {
            Text(
              stringResource(R.string.folders_empty),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp),
            )
          }
        }
        items(tree, key = { it.folder.id }) { node ->
          FolderRow(
            node = node,
            editMode = editMode,
            onOpen = { onOpenFolder(node.folder.id) },
            onRename = { dialog = HomeDialog.Rename(node) },
            onNewSubfolder = { dialog = HomeDialog.NewFolder(parent = node) },
            onMove = { dialog = HomeDialog.Move(node) },
            onDelete = { dialog = HomeDialog.Delete(node) },
            onShare = if (canShare) ({ dialog = HomeDialog.ShareFolder(node) }) else null,
          )
        }

        if (tags.isNotEmpty()) {
          item(key = "section_tags") { SectionHeader(stringResource(R.string.section_tags)) }
          item(key = "tag_chips") { TagChips(tags = tags, selected = filters.tag, onToggle = onTag) }
        }

        // comme dans Notes d'iOS : la corbeille, gardée 30 jours, après les dossiers
        item(key = "trash") {
          NavigationRow(
            icon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
            label = stringResource(R.string.trash_title),
            count = pluralStringResource(R.plurals.trash_count, trashCount, trashCount),
            onClick = onOpenTrash,
          )
        }

        item(key = "section_shared") {
          SectionHeader(stringResource(if (canShare || shares.isNotEmpty()) R.string.section_shared else R.string.section_sync))
        }
        items(shares, key = { "share_" + it.fileId }) { share ->
          val name = tree.firstOrNull { it.folder.id == share.folderId }?.folder?.name ?: return@items
          SharedRow(
            name = name,
            owner = share.owner,
            onOpen = { onOpenFolder(share.folderId) },
            onSend = { sendInvitation(share.fileId) },
            onEnd = { dialog = HomeDialog.EndShare(share, name) },
            onManage = if (share.owner) ({ dialog = HomeDialog.ManageAccess(share, name) }) else null,
          )
        }
        if (canShare) {
          item(key = "open_shared") {
            TextButton(
              onClick = { dialog = HomeDialog.OpenShared },
              modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.share_open)) }
          }
        }
        item(key = "drive_sync") { DriveSyncCard(onOpenLog = onOpenLog) }
      }
    }
  }

  if (askingExportPassword) {
    BackupPasswordDialog(
      forExport = true,
      wrongBefore = false,
      onConfirm = { password ->
        askingExportPassword = false
        if (password.isEmpty()) {
          exportBackup.launch(backupFileName())
        } else {
          backupPassword = password
          exportEncrypted.launch(encryptedBackupFileName())
        }
      },
      onDismiss = { askingExportPassword = false },
    )
  }

  restoreAsking?.let { (uri, wrong) ->
    BackupPasswordDialog(
      forExport = false,
      wrongBefore = wrong,
      onConfirm = { password ->
        restoreAsking = null
        restore(uri, password)
      },
      onDismiss = { restoreAsking = null },
    )
  }

  when (val current = dialog) {
    null -> {}

    is HomeDialog.NewFolder -> {
      TextInputDialog(
        title =
          current.parent?.let { stringResource(R.string.new_subfolder_title, it.folder.name) }
            ?: stringResource(R.string.new_folder_title),
        label = stringResource(R.string.folder_name),
        initial = "",
        confirmLabel = stringResource(R.string.action_create),
        onConfirm = { name ->
          viewModel.createFolder(name, current.parent?.folder?.id)
          announce(resources.getString(R.string.folder_created, name.trim()))
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.Rename -> {
      TextInputDialog(
        title = stringResource(R.string.rename_folder_title),
        label = stringResource(R.string.folder_name),
        initial = current.node.folder.name,
        confirmLabel = stringResource(R.string.action_ok),
        onConfirm = { name ->
          viewModel.renameFolder(current.node.folder.id, name)
          announce(resources.getString(R.string.folder_renamed, name.trim()))
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.Delete -> {
      ConfirmDialog(
        title = stringResource(R.string.delete_folder_title),
        text = stringResource(R.string.delete_folder_text, current.node.folder.name),
        confirmLabel = stringResource(R.string.action_delete),
        onConfirm = {
          viewModel.deleteFolder(current.node.folder.id)
          announce(resources.getString(R.string.folder_deleted))
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.DeleteNote -> {
      ConfirmDialog(
        title = stringResource(R.string.delete_note_title),
        text = stringResource(R.string.delete_note_text),
        confirmLabel = stringResource(R.string.action_delete),
        onConfirm = {
          viewModel.deleteNote(current.noteId)
          announce(resources.getString(R.string.note_deleted))
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.ShareFolder -> {
      ShareFolderDialog(
        folderName = current.node.folder.name,
        onConfirm = { email, readOnly ->
          announce(resources.getString(R.string.share_in_progress))
          viewModel.shareFolder(current.node.folder.id, email, readOnly) { fileId, error ->
            if (fileId != null) {
              announce(resources.getString(R.string.share_done, email.trim()))
              sendInvitation(fileId)
            } else {
              announce(resources.getString(R.string.share_failed, error.orEmpty()))
            }
          }
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.ManageAccess -> {
      AccessDialog(
        folderName = current.name,
        load = { onDone -> viewModel.listAccess(current.share, onDone) },
        onRemove = { person -> dialog = HomeDialog.RemoveAccess(current.share, current.name, person) },
        onEncrypt =
          if (current.share.owner && current.share.sealed.not()) {
            {
              dialog = null
              announce(resources.getString(R.string.share_encrypting))
              viewModel.encryptShare(current.share) { _, error ->
                announce(
                  if (error ==
                    null
                  ) {
                    resources.getString(R.string.share_encrypted, current.name)
                  } else {
                    resources.getString(R.string.share_failed, error)
                  },
                )
              }
            }
          } else {
            null
          },
        sealed = current.share.sealed,
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.RemoveAccess -> {
      val person = personName(current.person)
      ConfirmDialog(
        title = stringResource(R.string.access_remove_of, person),
        text = stringResource(R.string.access_remove_text, person, current.name),
        confirmLabel = stringResource(R.string.access_remove),
        onConfirm = {
          viewModel.removeAccess(current.share, current.person.id) { _, error ->
            announce(
              if (error == null) {
                resources.getString(R.string.access_removed, person)
              } else {
                resources.getString(R.string.share_failed, error)
              },
            )
            dialog = HomeDialog.ManageAccess(current.share, current.name)
          }
          dialog = null
        },
        onDismiss = { dialog = HomeDialog.ManageAccess(current.share, current.name) },
      )
    }

    is HomeDialog.EndShare -> {
      val owner = current.share.owner
      ConfirmDialog(
        title = stringResource(if (owner) R.string.share_stop else R.string.share_leave),
        text = stringResource(if (owner) R.string.share_stop_text else R.string.share_leave_text, current.name),
        confirmLabel = stringResource(if (owner) R.string.share_stop else R.string.share_leave),
        onConfirm = {
          viewModel.endShare(current.share) { _, error ->
            announce(
              if (error == null) {
                resources.getString(R.string.share_over)
              } else {
                resources.getString(R.string.share_failed, error)
              },
            )
          }
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    HomeDialog.OpenShared -> {
      TextInputDialog(
        title = stringResource(R.string.share_open),
        label = stringResource(R.string.share_link),
        initial = "",
        confirmLabel = stringResource(R.string.action_ok),
        onConfirm = { text ->
          val fileId = driveFileId(text)
          if (fileId == null) announce(linkInvalid) else openPicker(fileId)
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }

    is HomeDialog.Move -> {
      // un dossier ne peut aller ni dans lui-même ni dans un de ses sous-dossiers
      val excluded = folderWithDescendants(current.node.folder.id, tree.map { it.folder })
      FolderPickerDialog(
        title = stringResource(R.string.action_move),
        nodes = tree.filterNot { it.folder.id in excluded },
        currentFolderId = current.node.folder.parentId,
        onPick = { parentId ->
          viewModel.moveFolder(current.node.folder.id, parentId)
          dialog = null
        },
        onDismiss = { dialog = null },
      )
    }
  }

  if (filtering) {
    SearchFiltersDialog(
      filters = filters,
      inFolder = false,
      tags = tags,
      resultCount = results?.size ?: totalNotes,
      onChange = viewModel::setFilters,
      onDismiss = { filtering = false },
    )
  }

  val countText = results?.let { resultCountText(it.size) }
  val tagRemoved = stringResource(R.string.tag_filter_removed)
  LaunchedEffect(results) {
    if (announceCount) {
      announceCount = false
      announce(countText ?: tagRemoved)
    }
  }
}

/** « Toutes les notes » : un élément, lu avec son nombre de notes. */
@Composable
private fun NavigationRow(
  icon: @Composable () -> Unit,
  label: String,
  count: String,
  onClick: () -> Unit,
) {
  val description = stringResource(R.string.folder_a11y, label, count)
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .clickable(onClick = onClick)
        .semantics(mergeDescendants = true) {
          role = Role.Button
          contentDescription = description
        }.padding(horizontal = 16.dp, vertical = 12.dp),
  ) {
    icon()
    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 16.dp))
    Text(count, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
  }
  HorizontalDivider()
}

/**
 * Un dossier : lu « Nom, 3 notes » (« sous-dossier de niveau 2 » pour un sous-dossier) ;
 * renommer, créer un sous-dossier, déplacer et supprimer sont dans le menu d'actions TalkBack,
 * et visibles en mode « Modifier ».
 */
@Composable
private fun FolderRow(
  node: FolderNode,
  editMode: Boolean,
  onOpen: () -> Unit,
  onRename: () -> Unit,
  onNewSubfolder: () -> Unit,
  onMove: () -> Unit,
  onDelete: () -> Unit,
  // null: sharing between people goes through Google Drive only
  onShare: (() -> Unit)?,
) {
  val count = pluralStringResource(R.plurals.note_count, node.noteCount, node.noteCount)
  val description =
    when (node.depth) {
      0 -> stringResource(R.string.folder_a11y, node.folder.name, count)
      else -> stringResource(R.string.subfolder_a11y, node.folder.name, node.depth + 1, count)
    }
  val actions =
    listOfNotNull(
      CustomAccessibilityAction(stringResource(R.string.action_rename)) {
        onRename()
        true
      },
      CustomAccessibilityAction(stringResource(R.string.action_new_subfolder)) {
        onNewSubfolder()
        true
      },
      CustomAccessibilityAction(stringResource(R.string.action_move)) {
        onMove()
        true
      },
      CustomAccessibilityAction(stringResource(R.string.action_delete)) {
        onDelete()
        true
      },
      onShare?.let { share ->
        CustomAccessibilityAction(stringResource(R.string.action_share_folder)) {
          share()
          true
        }
      },
    )

  Column {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 56.dp)
          .padding(start = (node.depth * 24).dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            .weight(1f)
            .heightIn(min = 56.dp)
            .clickable(onClick = onOpen)
            .semantics(mergeDescendants = true) {
              role = Role.Button
              contentDescription = description
              customActions = actions
            }.padding(horizontal = 16.dp, vertical = 12.dp),
      ) {
        Icon(Icons.Filled.Folder, contentDescription = null)
        Text(
          node.folder.name,
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1f).padding(start = 16.dp),
        )
        Text(count, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (editMode) {
        if (onShare != null) {
          IconButton(onClick = onShare) {
            Icon(
              Icons.Filled.Share,
              contentDescription = stringResource(R.string.action_share_folder) + " " + node.folder.name,
            )
          }
        }
        IconButton(onClick = onRename) {
          Icon(
            Icons.Filled.DriveFileRenameOutline,
            contentDescription = stringResource(R.string.action_rename) + " " + node.folder.name,
          )
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete) + " " + node.folder.name)
        }
      }
    }
    HorizontalDivider()
  }
}

/** A shared folder: opens it; the invitation and the end of the sharing are in its actions. */
@Composable
private fun SharedRow(
  name: String,
  owner: Boolean,
  onOpen: () -> Unit,
  onSend: () -> Unit,
  onEnd: () -> Unit,
  onManage: (() -> Unit)?,
) {
  var menu by remember { mutableStateOf(false) }
  val state = stringResource(if (owner) R.string.share_by_you else R.string.share_with_you)
  val description = stringResource(R.string.folder_a11y, name, state)
  val sendLabel = stringResource(R.string.share_send)
  val endLabel = stringResource(if (owner) R.string.share_stop else R.string.share_leave)
  val moreLabel = stringResource(R.string.more_options) + " " + name
  val manageLabel = stringResource(R.string.share_manage)
  val actions =
    listOfNotNull(
      onManage?.let { manage ->
        CustomAccessibilityAction(manageLabel) {
          manage()
          true
        }
      },
      CustomAccessibilityAction(sendLabel) {
        onSend()
        true
      },
      CustomAccessibilityAction(endLabel) {
        onEnd()
        true
      },
    )

  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Column(
      modifier =
        Modifier
          .weight(1f)
          .heightIn(min = 56.dp)
          .clickable(onClick = onOpen)
          .semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = description
            customActions = actions
          }.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      Text(name, style = MaterialTheme.typography.titleMedium)
      Text(state, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    IconButton(onClick = { menu = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = moreLabel)
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      if (onManage != null) {
        DropdownMenuItem(
          text = { Text(manageLabel) },
          onClick = {
            menu = false
            onManage()
          },
        )
      }
      DropdownMenuItem(
        text = { Text(sendLabel) },
        onClick = {
          menu = false
          onSend()
        },
      )
      DropdownMenuItem(
        text = { Text(endLabel) },
        onClick = {
          menu = false
          onEnd()
        },
      )
    }
  }
  HorizontalDivider()
}

private const val SHARE_PAGE = "https://thomaszimmer13.github.io/indexnotes-site/partage.html"

/** An encrypted backup: the same dated name, ending in ".indexnotes". */
private fun encryptedBackupFileName(): String = backupFileName().removeSuffix(".zip") + ".indexnotes"

/** « IndexNotes-sauvegarde-2026-12-13.zip » : un nom daté, trié naturellement. */
private fun backupFileName(): String =
  "IndexNotes-sauvegarde-" +
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()) + ".zip"
