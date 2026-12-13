package fr.tzimmer.indexnotes.data.settings

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import fr.tzimmer.indexnotes.domain.Verbosity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** How the app speaks: the detail read for a note, and the voice's speed and pitch. */
data class AccessSettings(
  val verbosity: Verbosity = Verbosity.DETAILED,
  val speechRate: Float = 1f,
  val speechPitch: Float = 1f,
)

/** The accessibility settings, kept on the phone only. */
@Singleton
class AccessPreferences
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("accessibility", Context.MODE_PRIVATE)

    private val _settings =
      MutableStateFlow(
        AccessSettings(
          verbosity = Verbosity.entries.firstOrNull { it.name == prefs.getString(KEY_VERBOSITY, null) } ?: Verbosity.DETAILED,
          speechRate = prefs.getFloat(KEY_RATE, 1f),
          speechPitch = prefs.getFloat(KEY_PITCH, 1f),
        ),
      )
    val settings: StateFlow<AccessSettings> = _settings.asStateFlow()

    fun setVerbosity(value: Verbosity) {
      prefs.edit { putString(KEY_VERBOSITY, value.name) }
      _settings.value = _settings.value.copy(verbosity = value)
    }

    fun setSpeechRate(value: Float) {
      prefs.edit { putFloat(KEY_RATE, value) }
      _settings.value = _settings.value.copy(speechRate = value)
    }

    fun setSpeechPitch(value: Float) {
      prefs.edit { putFloat(KEY_PITCH, value) }
      _settings.value = _settings.value.copy(speechPitch = value)
    }

    private companion object {
      const val KEY_VERBOSITY = "verbosity"
      const val KEY_RATE = "speech_rate"
      const val KEY_PITCH = "speech_pitch"
    }
  }
