package fr.tzimmer.indexnotes.ui.editor

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

/** Android's text-to-speech, in French; [speaking] follows the reading. */
class Speaker(
  context: Context,
) : TextToSpeech.OnInitListener {
  private val tts = TextToSpeech(context.applicationContext, this)
  private var ready = false

  var speaking by mutableStateOf(false)
    private set

  /** The longest text the engine takes at once. */
  val maxLength: Int get() = TextToSpeech.getMaxSpeechInputLength()

  override fun onInit(status: Int) {
    ready = status == TextToSpeech.SUCCESS
    if (ready.not()) return
    tts.language = Locale.FRANCE
    tts.setOnUtteranceProgressListener(
      object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
          if (utteranceId == LAST) speaking = false
        }

        override fun onStop(
          utteranceId: String?,
          interrupted: Boolean,
        ) {
          speaking = false
        }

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

  /** Reads [chunks] one after the other; false when the voice is not available. */
  fun speak(chunks: List<String>): Boolean {
    if (ready.not() || chunks.isEmpty()) return false
    chunks.forEachIndexed { index, chunk ->
      val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
      tts.speak(chunk, mode, null, if (index == chunks.lastIndex) LAST else "part$index")
    }
    speaking = true
    return true
  }

  fun stop() {
    tts.stop()
    speaking = false
  }

  fun shutdown() {
    tts.stop()
    tts.shutdown()
  }

  private companion object {
    const val LAST = "last"
  }
}

/** A voice for this screen, stopped and released when the screen goes away. */
@Composable
fun rememberSpeaker(): Speaker {
  val context = LocalContext.current
  val speaker = remember { Speaker(context) }
  DisposableEffect(speaker) { onDispose { speaker.shutdown() } }
  return speaker
}
