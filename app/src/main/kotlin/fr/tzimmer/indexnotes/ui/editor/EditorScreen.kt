package fr.tzimmer.indexnotes.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.FolderPickerDialog
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer

/**
 * L'éditeur : « Retour », « Déplacer » et « Supprimer » en haut ; le dossier de la note et
 * l'état d'enregistrement ; le titre puis le texte. Une nouvelle note met le focus sur le titre.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
  onBack: () -> Unit,
  viewModel: EditorViewModel = hiltViewModel(),
) {
  val title by viewModel.title.collectAsStateWithLifecycle()
  val body by viewModel.body.collectAsStateWithLifecycle()
  val loaded by viewModel.loaded.collectAsStateWithLifecycle()
  val saved by viewModel.saved.collectAsStateWithLifecycle()
  val isNew by viewModel.isNew.collectAsStateWithLifecycle()
  val folderId by viewModel.folderId.collectAsStateWithLifecycle()
  val tree by viewModel.tree.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  var moving by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  val titleFocus = remember { FocusRequester() }

  val folderName = tree.firstOrNull { it.folder.id == folderId }?.folder?.name ?: stringResource(R.string.no_folder)
  val screenTitle = title.ifBlank { stringResource(R.string.untitled_note) }

  Scaffold(
    modifier = Modifier.semantics { paneTitle = screenTitle },
    topBar = {
      TopAppBar(
        title = { Text(screenTitle, maxLines = 1, modifier = Modifier.semantics { heading() }) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
          }
        },
        actions = {
          IconButton(onClick = { moving = true }) {
            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = stringResource(R.string.action_move))
          }
          IconButton(onClick = { deleting = true }) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
          }
        },
      )
    },
  ) { padding ->
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .padding(padding)
          .imePadding()
          .padding(horizontal = 16.dp),
    ) {
      Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
          stringResource(R.string.editor_in_folder, folderName),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        Text(
          stringResource(if (saved) R.string.editor_saved else R.string.editor_saving),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      OutlinedTextField(
        value = title,
        onValueChange = viewModel::setTitle,
        enabled = loaded,
        singleLine = true,
        label = { Text(stringResource(R.string.editor_title_label)) },
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
      )

      OutlinedTextField(
        value = body,
        onValueChange = viewModel::setBody,
        enabled = loaded,
        label = { Text(stringResource(R.string.editor_body_label)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f)
            .padding(top = 12.dp, bottom = 12.dp),
      )
    }
  }

  // une note toute neuve : le clavier s'ouvre sur le titre
  LaunchedEffect(loaded, isNew) {
    if (loaded && isNew) titleFocus.requestFocus()
  }

  if (moving) {
    FolderPickerDialog(
      title = stringResource(R.string.move_note_title),
      nodes = tree,
      currentFolderId = folderId,
      onPick = { target ->
        viewModel.move(target)
        val name = tree.firstOrNull { it.folder.id == target }?.folder?.name ?: resources.getString(R.string.no_folder)
        announce(resources.getString(R.string.note_moved, name))
        moving = false
      },
      onDismiss = { moving = false },
    )
  }

  if (deleting) {
    ConfirmDialog(
      title = stringResource(R.string.delete_note_title),
      text = stringResource(R.string.delete_note_text),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.delete()
        announce(resources.getString(R.string.note_deleted))
        deleting = false
        onBack()
      },
      onDismiss = { deleting = false },
    )
  }
}
