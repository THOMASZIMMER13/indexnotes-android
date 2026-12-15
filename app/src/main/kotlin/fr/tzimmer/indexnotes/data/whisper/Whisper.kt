package fr.tzimmer.indexnotes.data.whisper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.security.MessageDigest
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

  val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
}

/** Where a model stands on this phone. */
sealed interface ModelState {
  data object Absent : ModelState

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
}

/** No download on mobile data unless allowed: too big. */
class WifiNeeded : IOException("Wi-Fi needed")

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<WhisperModel, Job>()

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

    fun download(model: WhisperModel) {
      if (jobs[model]?.isActive == true) return
      jobs[model] =
        scope.launch {
          val result = runCatching { fetch(model) }
          set(
            model,
            result.fold(
              onSuccess = { ModelState.Ready },
              onFailure = { ModelState.Failed(if (it is WifiNeeded) WIFI else it.message ?: it.javaClass.simpleName) },
            ),
          )
          if (result.isSuccess && _chosen.value == null) choose(model)
        }
    }

    fun cancel(model: WhisperModel) {
      jobs.remove(model)?.cancel()
      File(dir, model.file + PART).delete()
      set(model, stateOf(model))
    }

    fun delete(model: WhisperModel) {
      cancel(model)
      File(dir, model.file).delete()
      set(model, ModelState.Absent)
    }

    /** A voice note written out on the phone; false when no model is ready. */
    suspend fun transcribe(audio: File): String =
      withContext(Dispatchers.Default) {
        val model = usable() ?: throw IOException("No Whisper model")
        if (WhisperNative.available.not()) throw IOException("Whisper unavailable on this phone")
        val samples = decode(audio)
        val handle = WhisperNative.load(File(dir, model.file).path)
        if (handle == 0L) throw IOException("Whisper model unreadable")
        try {
          val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)
          val bytes = WhisperNative.transcribe(handle, samples, LANGUAGE, threads) ?: throw IOException("Whisper failed")
          String(bytes, Charsets.UTF_8).trim()
        } finally {
          WhisperNative.free(handle)
        }
      }

    private suspend fun fetch(model: WhisperModel) =
      withContext(Dispatchers.IO) {
        if (_mobileData.value.not() && onUnmeteredNetwork().not()) throw WifiNeeded()
        set(model, ModelState.Downloading(0))
        val part = File(dir, model.file + PART)
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(Request.Builder().url(model.url).build()).execute().use { response ->
          if (response.isSuccessful.not()) throw IOException("HTTP ${response.code}")
          val total = response.body.contentLength().takeIf { it > 0 } ?: model.bytes
          var received = 0L
          var shown = 0
          response.body.byteStream().use { input ->
            part.outputStream().use { output ->
              val buffer = ByteArray(BUFFER)
              while (isActive) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                digest.update(buffer, 0, read)
                received += read
                val percent = (received * PERCENT / total).toInt()
                if (percent != shown) {
                  shown = percent
                  set(model, ModelState.Downloading(percent))
                }
              }
            }
          }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (hash != model.sha256) {
          part.delete()
          throw IOException("SHA-256")
        }
        if (part.renameTo(File(dir, model.file)).not()) throw IOException("Storage")
      }

    private fun onUnmeteredNetwork(): Boolean {
      val manager = context.getSystemService(ConnectivityManager::class.java)
      val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
      return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun stateOf(model: WhisperModel): ModelState =
      if (File(dir, model.file).length() == model.bytes) ModelState.Ready else ModelState.Absent

    private fun set(
      model: WhisperModel,
      state: ModelState,
    ) = _states.update { it + (model to state) }

    /** The audio of a file (a voice note, any audio format Android reads), ready for Whisper. */
    private fun decode(audio: File): FloatArray {
      val extractor = MediaExtractor()
      extractor.setDataSource(audio.path)
      val track =
        (0 until extractor.trackCount).firstOrNull {
          extractor
            .getTrackFormat(it)
            .getString(MediaFormat.KEY_MIME)
            .orEmpty()
            .startsWith("audio/")
        } ?: throw IOException("No audio")
      extractor.selectTrack(track)
      val format = extractor.getTrackFormat(track)
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME).orEmpty())
      val pcm = ShortList()
      try {
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (true) {
          if (inputDone.not()) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index >= 0) {
              val buffer = requireNotNull(codec.getInputBuffer(index))
              val size = extractor.readSampleData(buffer, 0)
              if (size < 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
              } else {
                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                extractor.advance()
              }
            }
          }
          val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)
          when {
            out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
              rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
              channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }

            out >= 0 -> {
              val buffer = requireNotNull(codec.getOutputBuffer(out))
              buffer.position(info.offset)
              buffer.limit(info.offset + info.size)
              val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
              while (shorts.hasRemaining() && pcm.size < MAX_SAMPLES) pcm.add(shorts.get())
              codec.releaseOutputBuffer(out, false)
              if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
          }
        }
      } finally {
        codec.stop()
        codec.release()
        extractor.release()
      }
      return toWhisperInput(pcm.toArray(), rate, channels)
    }

    /** Samples gathered without boxing each one. */
    private class ShortList {
      private var data = ShortArray(INITIAL)
      var size = 0
        private set

      fun add(value: Short) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
      }

      fun toArray(): ShortArray = data.copyOf(size)

      private companion object {
        const val INITIAL = 1 shl 16
      }
    }

    companion object {
      private const val DIR = "whisper"
      private const val PART = ".part"
      private const val KEY_CHOSEN = "chosen"
      private const val KEY_MOBILE = "mobile_data"
      private const val BUFFER = 256 * 1024
      private const val PERCENT = 100
      private const val TIMEOUT_US = 10_000L
      private const val MAX_THREADS = 4
      private const val LANGUAGE = "fr"
      const val WIFI = "wifi"

      // 30 minutes of 48 kHz stereo
      private const val MAX_SAMPLES = 30 * 60 * 48_000 * 2
    }
  }
