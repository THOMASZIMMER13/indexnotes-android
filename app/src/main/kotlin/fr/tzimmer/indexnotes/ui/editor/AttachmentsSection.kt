package fr.tzimmer.indexnotes.ui.editor

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.ai.GeminiClient
import fr.tzimmer.indexnotes.data.ai.GeminiKey
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.attachments.AttachmentTooLarge
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.local.AttachmentEntity
import fr.tzimmer.indexnotes.data.recording.Recording
import fr.tzimmer.indexnotes.data.recording.SavedRecording
import fr.tzimmer.indexnotes.data.recording.VoiceRecorder
import fr.tzimmer.indexnotes.data.whisper.WhisperModels
import fr.tzimmer.indexnotes.data.whisper.WhisperNative
import fr.tzimmer.indexnotes.domain.spokenDuration
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.named
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What a long task on an attachment gave: a text, or why it failed. */
sealed interface AttachmentOutcome {
  data class Text(
    val text: String,
  ) : AttachmentOutcome

  data class Failed(
    val reason: String,
  ) : AttachmentOutcome
}

@HiltViewModel
class AttachmentsViewModel
  @Inject
  constructor(
    savedStateHandle: SavedStateHandle,
    private val recorder: VoiceRecorder,
    private val store: AttachmentStore,
    private val imageText: ImageText,
    private val gemini: GeminiClient,
    geminiKey: GeminiKey,
    private val whisper: WhisperModels,
  ) : ViewModel() {
    private val noteId: String = checkNotNull(savedStateHandle.get<String>("noteId"))

    val attachments: StateFlow<List<AttachmentEntity>> =
      store.observe(noteId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    /** A Whisper model is downloaded: voice notes can be written out on the phone. */
    val whisperReady: StateFlow<Boolean> =
      whisper.states
        .map { WhisperNative.available && whisper.usable() != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    /** A voice note written out on the phone by Whisper: nothing leaves it. */
    fun transcribeHere(
      attachment: AttachmentEntity,
      onDone: (AttachmentOutcome) -> Unit,
    ) = runLong(onDone) { whisper.transcribe(store.file(attachment.id)) { _progress.value = it } }

    /** A Gemini key is saved: transcription of voice notes is offered. */
    val geminiReady: StateFlow<Boolean> = geminiKey.present

    /** The voice note being recorded, for this note or another one; null: none. */
    val recording: StateFlow<Recording?> = recorder.current

    fun isHere(recording: Recording?) = recording?.noteId == noteId

    private val _progress = MutableStateFlow<Int?>(null)

    /** How far the transcription is, in percent; null when that is not known. */
    val progress: StateFlow<Int?> = _progress.asStateFlow()

    private val _working = MutableStateFlow(false)

    /** A photo is being read or a voice note written out. */
    val working: StateFlow<Boolean> = _working.asStateFlow()
    private var job: Job? = null

    fun add(
      uri: Uri,
      onDone: (String?, Boolean) -> Unit,
    ) {
      viewModelScope.launch {
        try {
          onDone(store.add(noteId, uri).name, false)
        } catch (error: CancellationException) {
          throw error
        } catch (error: AttachmentTooLarge) {
          onDone(null, true)
        } catch (error: Exception) {
          onDone(null, false)
        }
      }
    }

    /** Starts recording a voice note from the microphone; false when it cannot. */
    fun startRecording(): Boolean = recorder.start(noteId)

    /** Stops and keeps the voice note; [onDone] receives null when nothing was kept. */
    fun stopRecording(onDone: (SavedRecording?) -> Unit) {
      viewModelScope.launch { onDone(runCatching { recorder.stop() }.getOrNull()) }
    }

    val canReadPhotos: Boolean get() = imageText.available

    /** The text of a photo, read on the phone. */
    fun readText(
      attachment: AttachmentEntity,
      onDone: (AttachmentOutcome) -> Unit,
    ) = runLong(onDone) { imageText.read(store.file(attachment.id)) }

    /** A voice note written out by Gemini, with the user's key. */
    fun transcribe(
      attachment: AttachmentEntity,
      onDone: (AttachmentOutcome) -> Unit,
    ) = runLong(onDone) { gemini.transcribe(store.file(attachment.id).readBytes(), attachment.mime) }

    fun remove(id: String) {
      viewModelScope.launch { store.remove(id) }
    }

    fun openUri(id: String): Uri = store.shareUri(id)

    /** Stops the long task under way. */
    fun cancelWork() {
      job?.cancel()
    }

    private fun runLong(
      onDone: (AttachmentOutcome) -> Unit,
      block: suspend () -> String,
    ) {
      if (_working.value) return
      _working.value = true
      job =
        viewModelScope.launch {
          val outcome =
            try {
              AttachmentOutcome.Text(block())
            } catch (error: CancellationException) {
              throw error
            } catch (error: OutOfMemoryError) {
              AttachmentOutcome.Failed("mémoire insuffisante")
            } catch (error: Exception) {
              AttachmentOutcome.Failed(error.message ?: error.javaClass.simpleName)
            } finally {
              _working.value = false
              _progress.value = null
            }
          onDone(outcome)
        }
    }

    private companion object {
      const val STOP_MS = 5_000L
    }
  }

/**
 * "Pièces jointes": the files joined to the note, each read with its kind and size, then its
 * buttons (Ouvrir, Lire le texte for a photo, Transcrire for a voice note with a Gemini key,
 * Supprimer). Below: "Joindre un fichier" and "Enregistrer une note vocale".
 */
@Composable
fun AttachmentsSection(
  locked: Boolean,
  onInsertText: (String) -> Unit,
  viewModel: AttachmentsViewModel = hiltViewModel(),
) {
  val attachments by viewModel.attachments.collectAsStateWithLifecycle()
  val recording by viewModel.recording.collectAsStateWithLifecycle()
  val geminiReady by viewModel.geminiReady.collectAsStateWithLifecycle()
  val whisperReady by viewModel.whisperReady.collectAsStateWithLifecycle()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  val context = LocalContext.current
  var removing by remember { mutableStateOf<AttachmentEntity?>(null) }
  val working by viewModel.working.collectAsStateWithLifecycle()
  val progress by viewModel.progress.collectAsStateWithLifecycle()
  val now =
    produceState(System.currentTimeMillis(), recording) {
      while (recording != null) {
        value = System.currentTimeMillis()
        delay(1_000)
      }
    }

  val start: () -> Unit = {
    if (viewModel.startRecording()) {
      announce(resources.getString(R.string.recording_started))
    } else {
      announce(resources.getString(R.string.recording_failed))
    }
  }
  val askMicrophone =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) start() else announce(resources.getString(R.string.recording_no_permission))
    }
  val pick =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri == null) return@rememberLauncherForActivityResult
      viewModel.add(uri) { name, tooLarge ->
        announce(
          when {
            name != null -> resources.getString(R.string.attachment_added, name)
            tooLarge -> resources.getString(R.string.attachment_too_large)
            else -> resources.getString(R.string.attachment_failed)
          },
        )
      }
    }
  val onOutcome: (AttachmentOutcome) -> Unit = { outcome ->
    when (outcome) {
      is AttachmentOutcome.Text -> {
        if (outcome.text.isBlank()) {
          announce(resources.getString(R.string.attachment_no_text))
        } else {
          onInsertText(outcome.text)
          announce(resources.getString(R.string.attachment_text_added))
        }
      }

      is AttachmentOutcome.Failed -> {
        announce(resources.getString(R.string.attachment_task_failed, outcome.reason))
      }
    }
  }

  Text(
    if (attachments.isEmpty()) {
      stringResource(R.string.attachments_header_empty)
    } else {
      pluralStringResource(R.plurals.attachments_header, attachments.size, attachments.size)
    },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
  )
  attachments.forEach { attachment ->
    val kind =
      stringResource(
        when {
          attachment.mime.startsWith("image/") -> R.string.attachment_image
          attachment.mime.startsWith("audio/") -> R.string.attachment_audio
          else -> R.string.attachment_document
        },
      )
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
      Text(
        attachment.name + ", " + kind + ", " + Formatter.formatShortFileSize(context, attachment.size),
        style = MaterialTheme.typography.bodyLarge,
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
          onClick = {
            val intent =
              Intent(Intent.ACTION_VIEW)
                .setDataAndType(viewModel.openUri(attachment.id), attachment.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
              context.startActivity(intent)
            } catch (error: ActivityNotFoundException) {
              announce(resources.getString(R.string.attachment_no_app))
            }
          },
          modifier = Modifier.heightIn(min = 48.dp).named(stringResource(R.string.attachment_open), attachment.name),
        ) { Text(stringResource(R.string.attachment_open)) }
        if (attachment.mime.startsWith("image/") && viewModel.canReadPhotos) {
          TextButton(
            enabled = working.not(),
            onClick = {
              announce(resources.getString(R.string.attachment_reading))
              viewModel.readText(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp).named(stringResource(R.string.attachment_read_text), attachment.name),
          ) { Text(stringResource(R.string.attachment_read_text)) }
        }
        // on the phone: also for a locked note, nothing is sent
        if (attachment.mime.startsWith("audio/") && whisperReady) {
          TextButton(
            enabled = working.not(),
            onClick = {
              announce(resources.getString(R.string.attachment_transcribing_here))
              viewModel.transcribeHere(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp).named(stringResource(R.string.attachment_transcribe_here), attachment.name),
          ) { Text(stringResource(R.string.attachment_transcribe_here)) }
        }
        // never for a locked note: its content does not leave the phone
        if (attachment.mime.startsWith("audio/") && geminiReady && locked.not()) {
          TextButton(
            enabled = working.not(),
            onClick = {
              announce(resources.getString(R.string.attachment_transcribing))
              viewModel.transcribe(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp).named(stringResource(R.string.attachment_transcribe), attachment.name),
          ) { Text(stringResource(R.string.attachment_transcribe)) }
        }
        TextButton(onClick = {
          removing = attachment
        }, modifier = Modifier.heightIn(min = 48.dp).named(stringResource(R.string.attachment_remove), attachment.name)) {
          Text(stringResource(R.string.attachment_remove))
        }
      }
      HorizontalDivider()
    }
  }
  if (working) {
    Text(
      progress?.let { stringResource(R.string.attachment_task_progress, it) } ?: stringResource(R.string.attachment_task_running),
      modifier = Modifier.padding(top = 8.dp),
    )
    OutlinedButton(
      onClick = {
        viewModel.cancelWork()
        announce(resources.getString(R.string.attachment_task_cancelled))
      },
      modifier = Modifier.padding(top = 4.dp),
    ) { Text(stringResource(R.string.attachment_task_cancel)) }
  }
  // read on demand: how long it has been recording, never announced by itself
  recording?.let { current ->
    val elapsed = durationText(resources, (now.value - current.startedAt) / 1_000)
    Text(
      stringResource(if (viewModel.isHere(current)) R.string.recording_running else R.string.recording_running_elsewhere, elapsed),
      modifier = Modifier.padding(top = 8.dp),
    )
  }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) {
      Icon(Icons.Filled.AttachFile, contentDescription = null)
      Text(stringResource(R.string.attachment_add), modifier = Modifier.padding(start = 8.dp))
    }
    OutlinedButton(
      onClick = {
        when {
          recording != null -> {
            viewModel.stopRecording { saved ->
              announce(
                if (saved != null) {
                  resources.getString(R.string.recording_saved, saved.name, durationText(resources, saved.seconds))
                } else {
                  resources.getString(R.string.recording_failed)
                },
              )
            }
          }

          ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
            start()
          }

          else -> {
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
          }
        }
      },
    ) {
      Icon(if (recording != null) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = null)
      Text(
        stringResource(if (recording != null) R.string.recording_stop else R.string.recording_start),
        modifier = Modifier.padding(start = 8.dp),
      )
    }
  }

  removing?.let { attachment ->
    ConfirmDialog(
      title = stringResource(R.string.attachment_remove),
      text = stringResource(R.string.attachment_remove_text, attachment.name),
      confirmLabel = stringResource(R.string.attachment_remove),
      onConfirm = {
        viewModel.remove(attachment.id)
        announce(resources.getString(R.string.attachment_removed, attachment.name))
        removing = null
      },
      onDismiss = { removing = null },
    )
  }
}

/** "1 heure, 2 minutes et 5 secondes", without the parts that are zero. */
private fun durationText(
  resources: Resources,
  seconds: Long,
): String {
  val duration = spokenDuration(seconds)
  val parts =
    listOf(
      R.plurals.duration_hours to duration.hours,
      R.plurals.duration_minutes to duration.minutes,
      R.plurals.duration_seconds to duration.seconds,
    ).filter { it.second > 0 }
  if (parts.isEmpty()) return resources.getQuantityString(R.plurals.duration_seconds, 0, 0)
  return parts.joinToString(", ") { (plural, count) -> resources.getQuantityString(plural, count, count) }
}
