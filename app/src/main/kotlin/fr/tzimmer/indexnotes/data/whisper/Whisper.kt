package fr.tzimmer.indexnotes.data.whisper

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.attachments.sha256Of
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Whisper models offered, from Hugging Face (ggerganov/whisper.cpp), quantized: the
 * bigger, the better and the slower. Each file is checked by its SHA-256 once downloaded.
 */
enum class WhisperModel(
  val file: String,
  val bytes: Long,
  val sha256: String,
) {
  TINY("ggml-tiny-q5_1.bin", 32_152_673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"),
  BASE("ggml-base-q5_1.bin", 59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
  SMALL("ggml-small-q5_1.bin", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
  LARGE_TURBO("ggml-large-v3-turbo-q5_0.bin", 574_041_195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"),
  ;

  val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/$REVISION/$file"
}

// the exact state of the Hugging Face repository these sizes and SHA-256 come from
private const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"

/** Where a model stands on this phone. */
sealed interface ModelState {
  data object Absent : ModelState

  /** Asked for, waiting for a network it may use; [percent] already received. */
  data class Waiting(
    val percent: Int,
  ) : ModelState

  /** [percent] of the file received. */
  data class Downloading(
    val percent: Int,
  ) : ModelState

  data object Ready : ModelState

  /** The last download failed: [reason]. */
  data class Failed(
    val reason: String,
  ) : ModelState
}

/** The bridge to whisper.cpp (libwhisperjni), built for 64-bit ARM phones. */
object WhisperNative {
  /** The library is on this phone (not on other processors, nor on an emulator). */
  val available: Boolean by lazy { runCatching { System.loadLibrary("whisperjni") }.isSuccess }

  external fun load(path: String): Long

  external fun transcribe(
    handle: Long,
    samples: FloatArray,
    language: String,
    threads: Int,
  ): ByteArray?

  external fun free(handle: Long)

  /** Stops the transcription under way, from another thread. */
  external fun cancel()
}

/**
 * The Whisper models of this phone: downloaded on request (Wi-Fi only unless mobile data is
 * allowed), checked, kept in the app's storage; the one chosen transcribes voice notes, on the
 * phone, without sending anything.
 */
@Singleton
class WhisperModels
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
  ) {
    private val prefs = context.getSharedPreferences("whisper", Context.MODE_PRIVATE)
    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }
    private val _states = MutableStateFlow(WhisperModel.entries.associateWith { stateOf(it) })
    val states: StateFlow<Map<WhisperModel, ModelState>> = _states.asStateFlow()

    private val _chosen = MutableStateFlow(WhisperModel.entries.firstOrNull { it.name == prefs.getString(KEY_CHOSEN, null) })

    /** The model used to transcribe; null: the first one downloaded. */
    val chosen: StateFlow<WhisperModel?> = _chosen.asStateFlow()

    private val _mobileData = MutableStateFlow(prefs.getBoolean(KEY_MOBILE, false))
    val mobileData: StateFlow<Boolean> = _mobileData.asStateFlow()

    fun setMobileData(allowed: Boolean) {
      prefs.edit { putBoolean(KEY_MOBILE, allowed) }
      _mobileData.value = allowed
      // the downloads that were waiting for the Wi-Fi follow the new choice
      wanted().forEach { WhisperDownloadWorker.start(context, it, allowed) }
    }

    private val _anyLanguage = MutableStateFlow(prefs.getBoolean(KEY_ANY_LANGUAGE, false))

    /** Whisper recognizes the language of each voice note; off: French. */
    val anyLanguage: StateFlow<Boolean> = _anyLanguage.asStateFlow()

    fun setAnyLanguage(enabled: Boolean) {
      prefs.edit { putBoolean(KEY_ANY_LANGUAGE, enabled) }
      _anyLanguage.value = enabled
    }

    /** The models asked for and not received yet: their download survives the app being closed. */
    private fun wanted(): List<WhisperModel> {
      val names = prefs.getStringSet(KEY_WANTED, emptySet()).orEmpty()
      return WhisperModel.entries.filter { it.name in names }
    }

    private fun setWanted(
      model: WhisperModel,
      wanted: Boolean,
    ) {
      val names = prefs.getStringSet(KEY_WANTED, emptySet()).orEmpty()
      prefs.edit { putStringSet(KEY_WANTED, if (wanted) names + model.name else names - model.name) }
    }

    fun choose(model: WhisperModel) {
      prefs.edit { putString(KEY_CHOSEN, model.name) }
      _chosen.value = model
    }

    /** The model that will transcribe: the chosen one if downloaded, else any downloaded. */
    fun usable(): WhisperModel? {
      val ready = WhisperModel.entries.filter { _states.value[it] == ModelState.Ready }
      return _chosen.value?.takeIf { it in ready } ?: ready.firstOrNull()
    }

    /** Asks for a model: received as soon as the network allows, even with the app closed. */
    fun download(model: WhisperModel) {
      setWanted(model, true)
      set(model, stateOf(model))
      WhisperDownloadWorker.start(context, model, _mobileData.value)
    }

    fun cancel(model: WhisperModel) {
      setWanted(model, false)
      WhisperDownloadWorker.stop(context, model)
      File(dir, model.file + PART).delete()
      set(model, stateOf(model))
    }

    fun delete(model: WhisperModel) {
      cancel(model)
      File(dir, model.file).delete()
      set(model, ModelState.Absent)
    }

    /**
     * A voice note written out on the phone, in pieces of [BLOCK_SECONDS] cut where nobody speaks:
     * an hour of sound never sits in memory at once. [onProgress]: the percentage done.
     */
    suspend fun transcribe(
      audio: File,
      onProgress: (Int) -> Unit = {},
    ): String =
      withContext(Dispatchers.Default) {
        val model = usable() ?: throw IOException(context.getString(R.string.whisper_error_no_model))
        if (WhisperNative.available.not()) throw IOException(context.getString(R.string.whisper_error_unavailable))
        checkMemory(model)
        val handle = WhisperNative.load(File(dir, model.file).path)
        if (handle == 0L) throw IOException(context.getString(R.string.whisper_error_unreadable))
        try {
          val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)
          val language = if (_anyLanguage.value) AUTO else FRENCH
          val text = StringBuilder()
          coroutineScope {
            // whisper.cpp does not know about coroutines: told to stop when this one is cancelled
            val watcher =
              launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                  awaitCancellation()
                } finally {
                  WhisperNative.cancel()
                }
              }
            readBlocks(audio, BLOCK_SECONDS) { samples, percent ->
              ensureActive()
              val bytes = WhisperNative.transcribe(handle, samples, language, threads)
              ensureActive()
              if (bytes == null) throw IOException(context.getString(R.string.whisper_error_failed))
              val piece = String(bytes, Charsets.UTF_8).trim()
              if (piece.isNotEmpty()) text.append(if (text.isEmpty()) "" else "\n").append(piece)
              onProgress(percent)
            }
            watcher.cancel()
          }
          text.toString()
        } finally {
          WhisperNative.free(handle)
        }
      }

    /** Android closes an app that asks for more memory than there is: said before, not after. */
    private fun checkMemory(model: WhisperModel) {
      val info = ActivityManager.MemoryInfo()
      context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
      if (info.availMem < model.bytes * MEMORY_FACTOR + MEMORY_MARGIN) throw IOException(context.getString(R.string.whisper_error_memory))
    }

    /** What the download worker does: receives the rest of the file, checks it, puts it in place. */
    internal suspend fun fetch(model: WhisperModel) =
      withContext(Dispatchers.IO) {
        if (stateOf(model) == ModelState.Ready) return@withContext
        val part = File(dir, model.file + PART)
        try {
          receive(model, part)
          if (part.length() != model.bytes || sha256Of(part) != model.sha256) {
            part.delete()
            throw IOException(context.getString(R.string.whisper_error_damaged))
          }
          if (part.renameTo(File(dir, model.file)).not()) throw IOException(context.getString(R.string.whisper_error_storage))
        } catch (error: CancellationException) {
          set(model, stateOf(model))
          throw error
        }
        setWanted(model, false)
        set(model, ModelState.Ready)
        if (_chosen.value == null) choose(model)
      }

    /** The download is given up: [reason] is shown, what was received stays for the next try. */
    internal fun failed(
      model: WhisperModel,
      reason: String,
    ) {
      setWanted(model, false)
      set(model, ModelState.Failed(reason))
    }

    /** The network went: the worker will go on by itself. */
    internal fun waiting(model: WhisperModel) = set(model, stateOf(model))

    private suspend fun receive(
      model: WhisperModel,
      part: File,
    ) = coroutineScope {
      val had = part.length()
      if (had >= model.bytes) return@coroutineScope
      if (dir.usableSpace < model.bytes - had + STORAGE_MARGIN) throw NoSpace(context.getString(R.string.whisper_error_storage))
      val request = Request.Builder().url(model.url)
      if (had > 0) request.header("Range", "bytes=$had-")
      client.newCall(request.build()).execute().use { response ->
        if (response.isSuccessful.not()) throw IOException("HTTP ${response.code}")
        // 206: the rest of the file; 200: the whole file again
        val resumed = response.code == HTTP_PARTIAL
        var received = if (resumed) had else 0L
        var shown = -1
        FileOutputStream(part, resumed).use { output ->
          response.body.byteStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
              ensureActive()
              val read = input.read(buffer)
              if (read < 0) break
              output.write(buffer, 0, read)
              received += read
              val percent = percentOf(received, model)
              if (percent != shown) {
                shown = percent
                set(model, ModelState.Downloading(percent))
              }
            }
          }
        }
        if (received < model.bytes) throw IOException("Connection closed")
      }
    }

    private fun percentOf(
      received: Long,
      model: WhisperModel,
    ) = (received * PERCENT / model.bytes).toInt().coerceIn(0, PERCENT)

    private fun stateOf(model: WhisperModel): ModelState =
      when {
        File(dir, model.file).length() == model.bytes -> ModelState.Ready
        model in wanted() -> ModelState.Waiting(percentOf(File(dir, model.file + PART).length(), model))
        else -> ModelState.Absent
      }

    private fun set(
      model: WhisperModel,
      state: ModelState,
    ) = _states.update { it + (model to state) }

    private companion object {
      const val DIR = "whisper"
      const val PART = ".part"
      const val KEY_CHOSEN = "chosen"
      const val KEY_MOBILE = "mobile_data"
      const val KEY_WANTED = "wanted"
      const val KEY_ANY_LANGUAGE = "any_language"
      const val BUFFER = 256 * 1024
      const val PERCENT = 100
      const val MAX_THREADS = 4
      const val FRENCH = "fr"
      const val AUTO = "auto"
      const val BLOCK_SECONDS = 120
      const val HTTP_PARTIAL = 206
      const val STORAGE_MARGIN = 50L * 1024 * 1024

      // whisper.cpp takes about the size of the model, and its working buffers
      const val MEMORY_FACTOR = 1.3
      const val MEMORY_MARGIN = 150L * 1024 * 1024
    }
  }

/** The phone is full: trying again changes nothing. */
class NoSpace(
  message: String,
) : IOException(message)
