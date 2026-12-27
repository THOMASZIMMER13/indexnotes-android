package fr.tzimmer.indexnotes.ui.editor

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.checklistItems
import fr.tzimmer.indexnotes.domain.fileNameFor
import fr.tzimmer.indexnotes.domain.insertLink
import fr.tzimmer.indexnotes.domain.insertTag
import fr.tzimmer.indexnotes.domain.linkAt
import fr.tzimmer.indexnotes.domain.nearbyBlock
import fr.tzimmer.indexnotes.domain.resolveLink
import fr.tzimmer.indexnotes.domain.speechChunks
import fr.tzimmer.indexnotes.domain.textBlocks
import fr.tzimmer.indexnotes.domain.toMarkdown
import fr.tzimmer.indexnotes.domain.toPlainText
import fr.tzimmer.indexnotes.domain.toggleBullet
import fr.tzimmer.indexnotes.domain.toggleHeading
import fr.tzimmer.indexnotes.domain.wordCount
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.FolderPickerDialog
import fr.tzimmer.indexnotes.ui.common.NoScreenLockDialog
import fr.tzimmer.indexnotes.ui.common.ReminderDialog
import fr.tzimmer.indexnotes.ui.common.SecureWindow
import fr.tzimmer.indexnotes.ui.common.TagPickerDialog
import fr.tzimmer.indexnotes.ui.common.TextInputDialog
import fr.tzimmer.indexnotes.ui.common.authenticate
import fr.tzimmer.indexnotes.ui.common.findFragmentActivity
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.common.reminderAnnouncement
import fr.tzimmer.indexnotes.ui.common.reminderText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * L'éditeur : « Retour », « Déplacer », « Supprimer » et « Plus d'options » (partager, exporter)
 * en haut ; le dossier et l'état d'enregistrement ; le titre, puis aussitôt le texte ; les cases à
 * cocher de la note ; « Outils » (dicter, listes, titres, lecture…) ; les pièces jointes et les
 * liens. Une nouvelle note met le focus sur le titre.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
  onBack: () -> Unit,
  onOpenNote: (String) -> Unit = {},
  viewModel: EditorViewModel = hiltViewModel(),
) {
  val title by viewModel.title.collectAsStateWithLifecycle()
  val body by viewModel.body.collectAsStateWithLifecycle()
  val loaded by viewModel.loaded.collectAsStateWithLifecycle()
  val saved by viewModel.saved.collectAsStateWithLifecycle()
  val isNew by viewModel.isNew.collectAsStateWithLifecycle()
  val folderId by viewModel.folderId.collectAsStateWithLifecycle()
  val tree by viewModel.tree.collectAsStateWithLifecycle()
  val locked by viewModel.locked.collectAsStateWithLifecycle()
  val pinned by viewModel.pinned.collectAsStateWithLifecycle()
  val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
  val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
  val reminderAt by viewModel.reminderAt.collectAsStateWithLifecycle()
  val tags by viewModel.tags.collectAsStateWithLifecycle()
  var reminding by remember { mutableStateOf(false) }
  var tagging by remember { mutableStateOf(false) }
  var browsingVersions by remember { mutableStateOf(false) }
  // the reading mode: the text as headings and lines, for TalkBack's heading navigation
  var reading by remember { mutableStateOf(false) }
  val speaker = rememberSpeaker()
  val checkedWord = stringResource(R.string.reading_checked)
  val uncheckedWord = stringResource(R.string.reading_unchecked)
  val versions by viewModel.versions.collectAsStateWithLifecycle()

  // le texte avec la position du curseur (pour la puce) ; suit le texte de la note quand il
  // change ailleurs (annuler, rétablir, case cochée, synchronisation)
  var bodyValue by remember { mutableStateOf(TextFieldValue(body)) }
  LaunchedEffect(body) {
    if (body != bodyValue.text) {
      bodyValue = TextFieldValue(body, TextRange(bodyValue.selection.start.coerceAtMost(body.length)))
    }
  }
  val unlocked by viewModel.unlocked.collectAsStateWithLifecycle()
  // verrouillée et pas encore ouverte : rien du texte n'est affiché
  val hidden = locked && unlocked.not()
  // a locked note: no screenshots, and hidden in the list of recent apps
  SecureWindow(locked)
  var noScreenLock by remember { mutableStateOf(false) }
  var typingCode by remember { mutableStateOf(false) }
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val allNotes by viewModel.allNotes.collectAsStateWithLifecycle()
  val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
  val inReadableShare by viewModel.inReadableShare.collectAsStateWithLifecycle()
  var linking by remember { mutableStateOf(false) }
  val untitledNote = stringResource(R.string.untitled_note)

  // a link: its note opens; a note that does not exist yet is created with that title
  val openLink: (String) -> Unit = { link ->
    val target = resolveLink(link, allNotes, untitledNote)?.takeIf { it.id != viewModel.noteId }
    if (target != null) {
      onOpenNote(target.id)
    } else {
      viewModel.createLinked(link) { id ->
        announce(resources.getString(R.string.link_created, link))
        onOpenNote(id)
      }
    }
  }
  val nextBlockLabel = stringResource(R.string.block_next)
  val previousBlockLabel = stringResource(R.string.block_previous)
  val nextHeadingLabel = stringResource(R.string.heading_next)
  val previousHeadingLabel = stringResource(R.string.heading_previous)

  // block navigation: the cursor goes to the start of the line, and the line is said
  fun goToBlock(
    forward: Boolean,
    headingsOnly: Boolean,
  ): Boolean {
    val stop = nearbyBlock(bodyValue.text, bodyValue.selection.start, forward, headingsOnly)
    if (stop == null) {
      announce(resources.getString(if (forward) R.string.block_end else R.string.block_start))
      return false
    }
    bodyValue = bodyValue.copy(selection = TextRange(stop.start))
    announce(blockSpeech(resources, stop.block))
    return true
  }
  var moving by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  var addingItem by remember { mutableStateOf(false) }
  var menu by remember { mutableStateOf(false) }
  val titleFocus = remember { FocusRequester() }

  val untitled = stringResource(R.string.untitled_note)
  val folderName = tree.firstOrNull { it.folder.id == folderId }?.folder?.name ?: stringResource(R.string.no_folder)
  val screenTitle = title.ifBlank { untitled }
  val items = checklistItems(body)

  // la dictée : la reconnaissance vocale d'Android, en français ; le texte s'ajoute à la fin
  val dictation =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      result.data
        ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
        ?.firstOrNull()
        ?.let { text ->
          viewModel.appendDictation(text)
          announce(resources.getString(R.string.dictation_added))
        }
    }

  // l'export : un fichier choisi par l'utilisateur (téléphone, Drive…), en Markdown ou texte brut
  fun writeExport(
    uri: android.net.Uri?,
    text: String,
  ) {
    if (uri == null) return
    scope.launch {
      val written =
        withContext(Dispatchers.IO) {
          runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
          }.getOrDefault(false)
        }
      announce(resources.getString(if (written) R.string.export_done else R.string.export_failed))
    }
  }
  val export =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
      writeExport(uri, toMarkdown(viewModel.current(), untitled))
    }
  val exportText =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
      writeExport(uri, toPlainText(viewModel.current(), untitled))
    }

  if (noScreenLock) {
    NoScreenLockDialog(
      onUseCode =
        if (viewModel.encryptionReady()) {
          {
            noScreenLock = false
            typingCode = true
          }
        } else {
          null
        },
      onDismiss = { noScreenLock = false },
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
        viewModel.unlockWithCode(code) { ok ->
          announce(resources.getString(if (ok) R.string.note_unlocked else R.string.vault_wrong_code))
        }
      },
      onDismiss = { typingCode = false },
    )
  }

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
          IconButton(onClick = { menu = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
          }
          DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (hidden.not()) {
              DropdownMenuItem(
                text = { Text(stringResource(if (locked) R.string.action_unlock_note else R.string.action_lock_note)) },
                onClick = {
                  menu = false
                  viewModel.setLocked(locked.not())
                  announce(
                    when {
                      locked -> resources.getString(R.string.note_lock_removed)
                      inReadableShare -> resources.getString(R.string.note_locked_shared)
                      viewModel.encryptionReady() -> resources.getString(R.string.note_locked_encrypted)
                      else -> resources.getString(R.string.note_locked_local)
                    },
                  )
                },
              )
            }
            DropdownMenuItem(
              text = { Text(stringResource(if (reminderAt == null) R.string.reminder_set else R.string.reminder_change)) },
              onClick = {
                menu = false
                reminding = true
              },
            )
            if (hidden) return@DropdownMenu
            DropdownMenuItem(
              text = { Text(stringResource(if (pinned) R.string.action_unpin else R.string.action_pin)) },
              onClick = {
                menu = false
                viewModel.setPinned(pinned.not())
                announce(resources.getString(if (pinned) R.string.note_unpinned else R.string.note_pinned))
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.versions_title)) },
              onClick = {
                menu = false
                browsingVersions = true
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_share)) },
              onClick = {
                menu = false
                val note = viewModel.current()
                val send =
                  Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, screenTitle)
                    putExtra(Intent.EXTRA_TEXT, toMarkdown(note, untitled))
                  }
                context.startActivity(Intent.createChooser(send, resources.getString(R.string.action_share)))
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_export)) },
              onClick = {
                menu = false
                export.launch(fileNameFor(viewModel.current(), untitled))
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_export_text)) },
              onClick = {
                menu = false
                exportText.launch(fileNameFor(viewModel.current(), untitled, extension = "txt"))
              },
            )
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
          .verticalScroll(rememberScrollState())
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
      reminderAt?.let { at ->
        Text(
          stringResource(R.string.reminder_current, reminderText(context, at)),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(bottom = 8.dp),
        )
      }

      if (hidden) {
        // la fenêtre d'Android (empreinte, visage ou code) : accessible avec TalkBack
        Text(
          stringResource(R.string.note_is_locked),
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.padding(vertical = 16.dp),
        )
        Button(
          onClick = {
            val activity = context.findFragmentActivity() ?: return@Button
            authenticate(
              activity = activity,
              title = resources.getString(R.string.unlock_prompt_title),
              onSuccess = {
                viewModel.unlock()
                announce(resources.getString(R.string.note_unlocked))
              },
              onFailure = { message -> announce(message) },
              onNoScreenLock = { noScreenLock = true },
            )
          },
        ) { Text(stringResource(R.string.action_unlock)) }
        return@Column
      }

      OutlinedTextField(
        value = title,
        onValueChange = viewModel::setTitle,
        enabled = loaded && readOnly.not(),
        singleLine = true,
        label = { Text(stringResource(R.string.editor_title_label)) },
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
      )

      if (readOnly) {
        Text(
          stringResource(R.string.note_read_only),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 8.dp),
        )
      }

      if (reading) {
        ReadingView(textBlocks(body))
      } else {
        OutlinedTextField(
          value = bodyValue,
          onValueChange = { value ->
            bodyValue = value
            viewModel.setBody(value.text)
          },
          enabled = loaded && readOnly.not(),
          label = { Text(stringResource(R.string.editor_body_label)) },
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 240.dp)
              .padding(top = 12.dp, bottom = 12.dp)
              // Alt+↓ / Alt+↑: next or previous line; with Shift, heading to heading
              .onPreviewKeyEvent { event ->
                val down = event.key == Key.DirectionDown
                if (event.type != KeyEventType.KeyDown || event.isAltPressed.not() || (down || event.key == Key.DirectionUp).not()) {
                  false
                } else {
                  goToBlock(down, event.isShiftPressed)
                  true
                }
              }.semantics {
                customActions =
                  listOf(
                    CustomAccessibilityAction(nextBlockLabel) { goToBlock(true, false) },
                    CustomAccessibilityAction(previousBlockLabel) { goToBlock(false, false) },
                    CustomAccessibilityAction(nextHeadingLabel) { goToBlock(true, true) },
                    CustomAccessibilityAction(previousHeadingLabel) { goToBlock(false, true) },
                  ) +
                  listOfNotNull(
                    linkAt(bodyValue.text, bodyValue.selection.start)?.let { link ->
                      CustomAccessibilityAction(resources.getString(R.string.link_open, link)) {
                        openLink(link)
                        true
                      }
                    },
                  )
              },
        )
      }

      if (items.isNotEmpty()) {
        Text(
          stringResource(R.string.checklist_header, items.count { it.checked }, items.size),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
        )
        items.forEach { item ->
          // une case : lue « Pain, case à cocher, non cochée » ; double-tap pour la cocher
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = item.checked, role = Role.Checkbox, onValueChange = { viewModel.toggleChecklist(item.line) }),
          ) {
            Checkbox(checked = item.checked, onCheckedChange = null)
            Text(item.text.ifBlank { stringResource(R.string.checklist_empty_item) }, modifier = Modifier.padding(start = 12.dp))
          }
        }
      }

      // a heading: TalkBack goes to the tools in one gesture, without crossing the text
      Text(
        stringResource(R.string.editor_tools),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp).semantics { heading() },
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        OutlinedButton(
          enabled = loaded,
          onClick = {
            val intent =
              Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                putExtra(RecognizerIntent.EXTRA_PROMPT, resources.getString(R.string.dictation_prompt))
              }
            try {
              dictation.launch(intent)
            } catch (_: ActivityNotFoundException) {
              announce(resources.getString(R.string.dictation_unavailable))
            }
          },
        ) {
          Icon(Icons.Filled.Mic, contentDescription = null)
          Text(stringResource(R.string.action_dictate), modifier = Modifier.padding(start = 8.dp))
        }
        OutlinedButton(enabled = loaded, onClick = { addingItem = true }) {
          Icon(Icons.Filled.AddTask, contentDescription = null)
          Text(stringResource(R.string.action_add_checkbox), modifier = Modifier.padding(start = 8.dp))
        }
        // la puce va sur la ligne du curseur dans le texte (et en repart au second appui)
        OutlinedButton(
          enabled = loaded,
          onClick = {
            val edit = toggleBullet(bodyValue.text, bodyValue.selection.start)
            val added = edit.text.length > bodyValue.text.length
            bodyValue = TextFieldValue(edit.text, TextRange(edit.cursor))
            viewModel.setBodyAsStep(edit.text)
            announce(resources.getString(if (added) R.string.bullet_added else R.string.bullet_removed))
          },
        ) {
          Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null)
          Text(stringResource(R.string.action_bullet), modifier = Modifier.padding(start = 8.dp))
        }
        // une étiquette (#courses) insérée au curseur : existante en un geste, ou nouvelle
        OutlinedButton(enabled = loaded && reading.not(), onClick = { linking = true }) {
          Icon(Icons.Filled.Link, contentDescription = null)
          Text(stringResource(R.string.link_insert), modifier = Modifier.padding(start = 8.dp))
        }
        OutlinedButton(enabled = loaded, onClick = { tagging = true }) {
          Icon(Icons.Filled.Tag, contentDescription = null)
          Text(stringResource(R.string.action_tag), modifier = Modifier.padding(start = 8.dp))
        }
        // la ligne du curseur devient un titre (« # »), ou redevient une ligne ordinaire
        OutlinedButton(
          enabled = loaded && reading.not(),
          onClick = {
            val edit = toggleHeading(bodyValue.text, bodyValue.selection.start)
            val added = edit.text.length > bodyValue.text.length
            bodyValue = TextFieldValue(edit.text, TextRange(edit.cursor))
            viewModel.setBodyAsStep(edit.text)
            announce(resources.getString(if (added) R.string.heading_added else R.string.heading_removed))
          },
        ) {
          Icon(Icons.Filled.Title, contentDescription = null)
          Text(stringResource(R.string.action_heading), modifier = Modifier.padding(start = 8.dp))
        }
        OutlinedButton(
          enabled = loaded,
          onClick = {
            reading = reading.not()
            announce(resources.getString(if (reading) R.string.reading_on else R.string.reading_off))
          },
        ) {
          Icon(if (reading) Icons.Filled.Edit else Icons.AutoMirrored.Filled.MenuBook, contentDescription = null)
          Text(stringResource(if (reading) R.string.action_editing else R.string.action_reading), modifier = Modifier.padding(start = 8.dp))
        }
        OutlinedButton(
          enabled = loaded,
          onClick = {
            if (speaker.speaking || speaker.paused) {
              speaker.stop()
            } else {
              val chunks = speechChunks(title, textBlocks(body), checkedWord, uncheckedWord, speaker.maxLength)
              if (speaker.speak(chunks).not()) announce(resources.getString(R.string.speech_unavailable))
            }
          },
        ) {
          val active = speaker.speaking || speaker.paused
          Icon(if (active) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
          Text(
            stringResource(if (active) R.string.action_stop_speaking else R.string.action_speak),
            modifier = Modifier.padding(start = 8.dp),
          )
        }
        // while the voice reads: pause and resume, a piece back or forward
        if (speaker.speaking || speaker.paused) {
          OutlinedButton(onClick = { if (speaker.paused) speaker.resume() else speaker.pause() }) {
            Icon(if (speaker.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = null)
            Text(
              stringResource(if (speaker.paused) R.string.speech_resume else R.string.speech_pause),
              modifier = Modifier.padding(start = 8.dp),
            )
          }
          IconButton(onClick = { speaker.skip(-1) }) {
            Icon(Icons.Filled.FastRewind, contentDescription = stringResource(R.string.speech_previous))
          }
          IconButton(onClick = { speaker.skip(1) }) {
            Icon(Icons.Filled.FastForward, contentDescription = stringResource(R.string.speech_next))
          }
        }
        IconButton(
          enabled = canUndo,
          onClick = { if (viewModel.undo()) announce(resources.getString(R.string.undone)) },
        ) {
          Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.action_undo))
        }
        IconButton(
          enabled = canRedo,
          onClick = { if (viewModel.redo()) announce(resources.getString(R.string.redone)) },
        ) {
          Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.action_redo))
        }
      }

      // le compteur : lu à la demande, sans annonce à chaque frappe
      Text(
        stringResource(
          R.string.word_count,
          pluralStringResource(R.plurals.words, wordCount(body), wordCount(body)),
          pluralStringResource(R.plurals.characters, body.length, body.length),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
      )

      AttachmentsSection(
        locked = locked,
        onInsertText = { text -> viewModel.appendDictation(text) },
      )

      NoteLinksSection(
        current = viewModel.current(),
        notes = allNotes,
        onOpen = onOpenNote,
        onCreate = openLink,
      )
    }
  }

  // une note toute neuve : le clavier s'ouvre sur le titre
  LaunchedEffect(loaded, isNew) {
    if (loaded && isNew) titleFocus.requestFocus()
  }

  // une mise à jour arrivée d'un autre appareil pendant la lecture
  LaunchedEffect(viewModel) {
    viewModel.updatedElsewhere.collect { announce(resources.getString(R.string.note_updated_elsewhere)) }
  }

  if (addingItem) {
    TextInputDialog(
      title = stringResource(R.string.action_add_checkbox),
      label = stringResource(R.string.checklist_item_label),
      initial = "",
      confirmLabel = stringResource(R.string.action_ok),
      onConfirm = { text ->
        viewModel.addChecklist(text)
        announce(resources.getString(R.string.checklist_added, text.trim()))
        addingItem = false
      },
      onDismiss = { addingItem = false },
    )
  }

  if (browsingVersions) {
    VersionsDialog(
      versions = versions,
      currentTitle = title,
      currentBody = body,
      onRestore = { version ->
        viewModel.restore(version)
        announce(resources.getString(R.string.version_restored, reminderText(context, version.savedAt)))
        browsingVersions = false
      },
      onDismiss = { browsingVersions = false },
    )
  }

  if (linking) {
    LinkPickerDialog(
      currentId = viewModel.noteId,
      notes = allNotes,
      onPick = { title ->
        val edit = insertLink(bodyValue.text, bodyValue.selection.start, title)
        bodyValue = TextFieldValue(edit.text, TextRange(edit.cursor))
        viewModel.setBodyAsStep(edit.text)
        announce(resources.getString(R.string.link_inserted, title))
        linking = false
      },
      onDismiss = { linking = false },
    )
  }

  if (tagging) {
    TagPickerDialog(
      tags = tags,
      onPick = { tag ->
        val edit = insertTag(bodyValue.text, bodyValue.selection.start, tag)
        bodyValue = TextFieldValue(edit.text, TextRange(edit.cursor))
        viewModel.setBodyAsStep(edit.text)
        announce(resources.getString(R.string.tag_added, tag))
        tagging = false
      },
      onDismiss = { tagging = false },
    )
  }

  if (reminding) {
    ReminderDialog(
      current = reminderAt,
      onSet = { at, allowed ->
        viewModel.setReminder(at)
        announce(reminderAnnouncement(context, at, allowed))
        reminding = false
      },
      onDismiss = { reminding = false },
    )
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
