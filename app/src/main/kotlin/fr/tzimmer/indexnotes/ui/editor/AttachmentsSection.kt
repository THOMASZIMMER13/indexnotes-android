package fr.tzimmer.indexnotes.ui.editor

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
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
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.ai.GeminiClient
import fr.tzimmer.indexnotes.data.ai.GeminiKey
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.attachments.AttachmentTooLarge
import fr.tzimmer.indexnotes.data.attachments.ImageText
import fr.tzimmer.indexnotes.data.local.AttachmentEntity
import fr.tzimmer.indexnotes.data.whisper.WhisperModels
import fr.tzimmer.indexnotes.data.whisper.WhisperNative
import fr.tzimmer.indexnotes.ui.common.ConfirmDialog
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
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
    @ApplicationContext private val context: Context,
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
    ) = runLong(onDone) { whisper.transcribe(store.file(attachment.id)) }

    /** A Gemini key is saved: transcription of voice notes is offered. */
    val geminiReady: StateFlow<Boolean> = geminiKey.present

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null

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
    fun startRecording(): Boolean {
      if (recorder != null) return true
      val file = store.newRecordingFile()
      val made =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          MediaRecorder(context)
        } else {
          @Suppress("DEPRECATION")
          MediaRecorder()
        }
      return try {
        made.setAudioSource(MediaRecorder.AudioSource.MIC)
        made.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        made.setAudioEncodingBitRate(BIT_RATE)
        made.setAudioSamplingRate(SAMPLE_RATE)
        made.setOutputFile(file.path)
        made.prepare()
        made.start()
        recorder = made
        recordingFile = file
        _recording.value = true
        true
      } catch (error: Exception) {
        made.release()
        file.delete()
        false
      }
    }

    /** Stops and keeps the voice note; [onDone] receives its name, or null when nothing was kept. */
    fun stopRecording(onDone: (String?) -> Unit) {
      val made = recorder ?: return onDone(null)
      val file = recordingFile
      recorder = null
      recordingFile = null
      _recording.value = false
      val ok = runCatching { made.stop() }.isSuccess
      made.release()
      if (ok.not() || file == null) {
        file?.delete()
        return onDone(null)
      }
      val name = "Note vocale du " + DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date()) + ".m4a"
      viewModelScope.launch { onDone(runCatching { store.addRecording(noteId, file, name).name }.getOrNull()) }
    }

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

    private fun runLong(
      onDone: (AttachmentOutcome) -> Unit,
      block: suspend () -> String,
    ) {
      viewModelScope.launch {
        val outcome =
          try {
            AttachmentOutcome.Text(block())
          } catch (error: CancellationException) {
            throw error
          } catch (error: Exception) {
            AttachmentOutcome.Failed(error.message ?: error.javaClass.simpleName)
          }
        onDone(outcome)
      }
    }

    override fun onCleared() {
      recorder?.let { runCatching { it.stop() } }
      recorder?.release()
      recordingFile?.delete()
    }

    private companion object {
      const val STOP_MS = 5_000L
      const val BIT_RATE = 64_000
      const val SAMPLE_RATE = 44_100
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
  var working by remember { mutableStateOf(false) }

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
    working = false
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
          modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.attachment_open)) }
        if (attachment.mime.startsWith("image/")) {
          TextButton(
            enabled = working.not(),
            onClick = {
              working = true
              announce(resources.getString(R.string.attachment_reading))
              viewModel.readText(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) { Text(stringResource(R.string.attachment_read_text)) }
        }
        // on the phone: also for a locked note, nothing is sent
        if (attachment.mime.startsWith("audio/") && whisperReady) {
          TextButton(
            enabled = working.not(),
            onClick = {
              working = true
              announce(resources.getString(R.string.attachment_transcribing_here))
              viewModel.transcribeHere(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) { Text(stringResource(R.string.attachment_transcribe_here)) }
        }
        // never for a locked note: its content does not leave the phone
        if (attachment.mime.startsWith("audio/") && geminiReady && locked.not()) {
          TextButton(
            enabled = working.not(),
            onClick = {
              working = true
              announce(resources.getString(R.string.attachment_transcribing))
              viewModel.transcribe(attachment, onOutcome)
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) { Text(stringResource(R.string.attachment_transcribe)) }
        }
        TextButton(onClick = { removing = attachment }, modifier = Modifier.heightIn(min = 48.dp)) {
          Text(stringResource(R.string.attachment_remove))
        }
      }
      HorizontalDivider()
    }
  }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) {
      Icon(Icons.Filled.AttachFile, contentDescription = null)
      Text(stringResource(R.string.attachment_add), modifier = Modifier.padding(start = 8.dp))
    }
    OutlinedButton(
      onClick = {
        when {
          recording -> {
            viewModel.stopRecording { name ->
              announce(
                if (name != null) resources.getString(R.string.recording_saved, name) else resources.getString(R.string.recording_failed),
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
      Icon(if (recording) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = null)
      Text(
        stringResource(if (recording) R.string.recording_stop else R.string.recording_start),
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
