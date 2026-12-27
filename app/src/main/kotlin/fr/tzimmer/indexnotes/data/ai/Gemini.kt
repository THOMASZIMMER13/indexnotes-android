package fr.tzimmer.indexnotes.data.ai

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.data.crypto.KeystoreBox
import fr.tzimmer.indexnotes.data.crypto.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A refusal of the Gemini API (a wrong key: 400 or 403, no more quota: 429…). */
class GeminiException(
  val code: Int,
  message: String,
) : IOException("Gemini $code: $message")

/**
 * The user's own Gemini API key, to transcribe voice notes and read photos. It is kept encrypted
 * by a key of the Android Keystore, on this phone only: it never goes to Drive nor in backups.
 */
@Singleton
class GeminiKey
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("gemini", Context.MODE_PRIVATE)
    private val box: SecretBox = KeystoreBox("indexnotes_gemini")
    private val _present = MutableStateFlow(prefs.contains(KEY_SEALED))
    val present: StateFlow<Boolean> = _present.asStateFlow()

    fun set(key: String) {
      prefs.edit { putString(KEY_SEALED, box.seal(key.trim().toByteArray())) }
      _present.value = true
    }

    fun clear() {
      prefs.edit { remove(KEY_SEALED) }
      _present.value = false
    }

    fun get(): String? = prefs.getString(KEY_SEALED, null)?.let { runCatching { String(box.open(it)) }.getOrNull() }

    private companion object {
      const val KEY_SEALED = "sealed_key"
    }
  }

/**
 * Gemini, through its REST API with the user's key (no Google SDK): a file (audio or image)
 * and an instruction, the text answered. Never called for a locked note.
 */
@Singleton
class GeminiClient
  @Inject
  constructor(
    private val key: GeminiKey,
  ) {
    private val client =
      OkHttpClient
        .Builder()
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .build()

    /** A voice note written out, in its language. */
    suspend fun transcribe(
      audio: ByteArray,
      mime: String,
    ): String = ask(TRANSCRIBE, audio, mime)

    /** Every word visible on a photo, line by line. */
    suspend fun readImage(
      image: ByteArray,
      mime: String,
    ): String = ask(READ_IMAGE, image, mime)

    private suspend fun ask(
      instruction: String,
      bytes: ByteArray,
      mime: String,
    ): String =
      withContext(Dispatchers.IO) {
        val apiKey = key.get() ?: throw GeminiException(0, "no key")
        if (bytes.size > MAX_BYTES) throw GeminiException(HTTP_TOO_LARGE, "14 Mo au plus")
        val inline = JSONObject().put("mime_type", mime).put("data", Base64.getEncoder().encodeToString(bytes))
        val parts = JSONArray().put(JSONObject().put("text", instruction)).put(JSONObject().put("inline_data", inline))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        val request =
          Request
            .Builder()
            .url("$BASE/models/$MODEL:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
          val text = response.body.string()
          if (response.isSuccessful.not()) throw GeminiException(response.code, text.take(MAX_ERROR))
          val answer =
            JSONObject(text)
              .optJSONArray("candidates")
              ?.optJSONObject(0)
              ?.optJSONObject("content")
              ?.optJSONArray("parts")
          (0 until (answer?.length() ?: 0)).joinToString("") { answer?.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        }
      }

    private companion object {
      const val BASE = "https://generativelanguage.googleapis.com/v1beta"
      const val MODEL = "gemini-3.5-flash"
      const val HTTP_TOO_LARGE = 413

      // a request holds 20 MB at most, and Base64 makes the file a third bigger
      const val MAX_BYTES = 14 * 1024 * 1024
      const val CONNECT_SECONDS = 15L
      const val READ_SECONDS = 180L
      const val MAX_ERROR = 200
      val JSON = "application/json; charset=UTF-8".toMediaType()
      const val TRANSCRIBE =
        "Transcris fidèlement cet enregistrement, dans sa langue. Réponds uniquement par le texte transcrit, sans commentaire."
      const val READ_IMAGE =
        "Recopie tout le texte visible sur cette image, ligne par ligne, dans l'ordre de lecture. Réponds uniquement par ce texte."
    }
  }
