package fr.tzimmer.indexnotes.ui.editor

import android.content.Context
import android.content.res.Resources
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.BlockKind
import fr.tzimmer.indexnotes.domain.TextBlock
import fr.tzimmer.indexnotes.ui.common.LocalAccess
import java.util.Locale

/**
 * The reading mode: each line of the note is its own element, and "# Titre" lines are headings,
 * so TalkBack moves from heading to heading (heading navigation, or the rotor).
 */
@Composable
fun ReadingView(
  blocks: List<TextBlock>,
  modifier: Modifier = Modifier,
) {
  val checked = stringResource(R.string.reading_checked)
  val unchecked = stringResource(R.string.reading_unchecked)
  Column(modifier = modifier.fillMaxWidth().padding(vertical = 12.dp)) {
    if (blocks.isEmpty()) Text(stringResource(R.string.reading_empty))
    blocks.forEach { block ->
      when (block.kind) {
        BlockKind.HEADING -> {
          Text(
            block.text,
            style = if (block.level <= 1) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
          )
        }

        BlockKind.CHECKED, BlockKind.UNCHECKED -> {
          val isChecked = block.kind == BlockKind.CHECKED
          Text(
            (if (isChecked) "☑ " else "☐ ") + block.text,
            modifier =
              Modifier.padding(vertical = 4.dp).semantics {
                contentDescription = block.text + ", " + if (isChecked) checked else unchecked
              },
          )
        }

        BlockKind.BULLET -> {
          Text("• " + block.text, modifier = Modifier.padding(vertical = 4.dp).semantics { contentDescription = block.text })
        }

        BlockKind.TEXT -> {
          Text(block.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
        }
      }
    }
  }
}

/** What is said when block navigation reaches a line: "Titre 2, Travail", "Pain, non cochée"… */
fun blockSpeech(
  resources: Resources,
  block: TextBlock,
): String =
  when (block.kind) {
    BlockKind.HEADING -> resources.getString(R.string.block_heading, block.level, block.text)
    BlockKind.CHECKED -> block.text + ", " + resources.getString(R.string.reading_checked)
    BlockKind.UNCHECKED -> block.text + ", " + resources.getString(R.string.reading_unchecked)
    BlockKind.BULLET, BlockKind.TEXT -> block.text
  }

/**
 * Android's text-to-speech, in French. The text is read piece by piece (a line, or a part of a
 * long line), so it can be paused and resumed where it was, or moved a piece back or forward.
 */
class Speaker(
  context: Context,
) : TextToSpeech.OnInitListener {
  private val tts = TextToSpeech(context.applicationContext, this)
  private var ready = false
  private var chunks: List<String> = emptyList()

  // the piece being read, from the engine's thread
  @Volatile private var position = 0

  var speaking by mutableStateOf(false)
    private set

  /** Stopped by "Pause": "Reprendre" goes on from the piece that was being read. */
  var paused by mutableStateOf(false)
    private set

  /** The longest text the engine takes at once. */
  val maxLength: Int get() = TextToSpeech.getMaxSpeechInputLength()

  override fun onInit(status: Int) {
    ready = status == TextToSpeech.SUCCESS
    if (ready.not()) return
    tts.language = Locale.FRANCE
    tts.setOnUtteranceProgressListener(
      object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
          utteranceId?.removePrefix(PART)?.toIntOrNull()?.let { position = it }
        }

        override fun onDone(utteranceId: String?) {
          if (utteranceId == PART + chunks.lastIndex) {
            speaking = false
            position = 0
          }
        }

        override fun onStop(
          utteranceId: String?,
          interrupted: Boolean,
        ) = Unit

        override fun onError(
          utteranceId: String?,
          errorCode: Int,
        ) {
          speaking = false
        }

        @Deprecated("Replaced by onError(String, Int), still required by the abstract class")
        override fun onError(utteranceId: String?) {
          speaking = false
        }
      },
    )
  }

  /** The voice's speed and pitch (1: normal). */
  fun configure(
    rate: Float,
    pitch: Float,
  ) {
    tts.setSpeechRate(rate)
    tts.setPitch(pitch)
  }

  /** Reads [chunks] from the start; false when the voice is not available. */
  fun speak(chunks: List<String>): Boolean {
    if (ready.not() || chunks.isEmpty()) return false
    this.chunks = chunks
    return speakFrom(0)
  }

  private fun speakFrom(index: Int): Boolean {
    val from = index.coerceIn(0, chunks.lastIndex)
    position = from
    tts.stop()
    for (i in from..chunks.lastIndex) {
      tts.speak(chunks[i], TextToSpeech.QUEUE_ADD, null, PART + i)
    }
    speaking = true
    paused = false
    return true
  }

  /** Stops the voice, keeping the place. */
  fun pause() {
    if (speaking.not()) return
    tts.stop()
    speaking = false
    paused = true
  }

  /** Goes on from the piece that was being read. */
  fun resume(): Boolean = ready && chunks.isNotEmpty() && speakFrom(position)

  /** The piece before ([delta] -1) or after (+1) the one being read. */
  fun skip(delta: Int): Boolean = ready && chunks.isNotEmpty() && speakFrom(position + delta)

  fun stop() {
    tts.stop()
    speaking = false
    paused = false
    position = 0
  }

  fun shutdown() {
    tts.stop()
    tts.shutdown()
  }

  private companion object {
    const val PART = "part"
  }
}

/** A voice for this screen, with the speed and pitch of the settings; released with the screen. */
@Composable
fun rememberSpeaker(): Speaker {
  val context = LocalContext.current
  val access = LocalAccess.current
  val speaker = remember { Speaker(context) }
  SideEffect { speaker.configure(access.speechRate, access.speechPitch) }
  DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
  return speaker
}
