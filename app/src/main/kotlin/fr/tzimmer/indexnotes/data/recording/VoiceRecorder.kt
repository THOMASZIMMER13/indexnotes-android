package fr.tzimmer.indexnotes.data.recording

import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.attachments.AttachmentStore
import fr.tzimmer.indexnotes.data.log.AppLog
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

/** A voice note being recorded, for the note [noteId]. */
data class Recording(
  val noteId: String,
  val startedAt: Long,
)

/** A voice note kept: its name and how long it is. */
data class SavedRecording(
  val name: String,
  val seconds: Long,
)

/**
 * The voice note being recorded, one at a time. It belongs to the app, not to a screen: it goes
 * on when the editor closes, when another app opens and with the screen off ([RecordingService]).
 * The file is written as it goes, in a format that can be read even if the phone stops midway;
 * [recover] then joins it to its note at the next opening.
 */
@Singleton
class VoiceRecorder
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val store: AttachmentStore,
    private val repository: NotesRepository,
    private val log: AppLog,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _current = MutableStateFlow<Recording?>(null)
    val current: StateFlow<Recording?> = _current.asStateFlow()

    private var recorder: MediaRecorder? = null
    private var file: File? = null

    /** Starts recording for [noteId]; false when the microphone cannot be used, or is already in use here. */
    @Synchronized
    fun start(noteId: String): Boolean {
      if (recorder != null) return false
      if (open(noteId).not()) return false
      _current.value = Recording(noteId, System.currentTimeMillis())
      try {
        ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
      } catch (error: IllegalStateException) {
        // no notification possible right now: the recording goes on while the app is in front
        log.log("Note vocale : service refusé (${error.javaClass.simpleName})")
      }
      return true
    }

    private fun open(noteId: String): Boolean {
      val target = store.newRecordingFile(noteId)
      val made =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          MediaRecorder(context)
        } else {
          @Suppress("DEPRECATION")
          MediaRecorder()
        }
      return try {
        made.setAudioSource(MediaRecorder.AudioSource.MIC)
        made.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
        made.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        made.setAudioChannels(1)
        made.setAudioEncodingBitRate(BIT_RATE)
        made.setAudioSamplingRate(SAMPLE_RATE)
        made.setMaxFileSize(AttachmentStore.MAX_BYTES.toLong())
        made.setOutputFile(target.path)
        made.setOnInfoListener { _, what, _ ->
          if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) nextPart()
        }
        made.setOnErrorListener { _, what, _ ->
          log.log("Note vocale : interrompue par Android ($what)")
          scope.launch { stop() }
        }
        made.prepare()
        made.start()
        recorder = made
        file = target
        true
      } catch (error: Exception) {
        made.release()
        target.delete()
        log.log("Note vocale : micro indisponible (${error.javaClass.simpleName})")
        false
      }
    }

    /** The largest size for a file is reached (about an hour): kept, and the rest goes in another one. */
    private fun nextPart() {
      val recording = _current.value ?: return
      val done = close()
      if (open(recording.noteId).not()) _current.value = null
      if (done != null) scope.launch { keep(recording.noteId, done) }
    }

    @Synchronized
    private fun close(): File? {
      val made = recorder ?: return null
      val written = file
      recorder = null
      file = null
      runCatching { made.stop() }
      made.release()
      return written
    }

    /** Stops and joins the voice note to its note; null when nothing was recorded. */
    suspend fun stop(): SavedRecording? {
      val recording = _current.value ?: return null
      val done = close()
      _current.value = null
      return done?.let { keep(recording.noteId, it) }
    }

    /** What a recording cut short (phone off, app stopped) left: joined to its note. */
    suspend fun recover() {
      val open = file
      for (left in store.recordings().filter { it != open }) {
        val noteId = AttachmentStore.noteOfRecording(left) ?: continue
        if (keep(noteId, left) != null) log.log("Note vocale interrompue retrouvée et ajoutée à sa note")
      }
    }

    private suspend fun keep(
      noteId: String,
      recording: File,
    ): SavedRecording? =
      withContext(Dispatchers.IO) {
        val seconds = recording.length() * BITS / BIT_RATE
        if (recording.length() < SMALLEST) {
          recording.delete()
          return@withContext null
        }
        val at = Date(recording.lastModified())
        val name = "Note vocale du " + DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(at) + ".aac"
        repository.ensureNote(noteId, name.removeSuffix(".aac"))
        store.addRecording(noteId, recording, name)
        SavedRecording(name, seconds)
      }

    private companion object {
      const val BIT_RATE = 64_000
      const val SAMPLE_RATE = 44_100
      const val BITS = 8L

      // less than this holds no sound
      const val SMALLEST = 512L
    }
  }
