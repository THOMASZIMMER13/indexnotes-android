package fr.tzimmer.indexnotes.data.crypto

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Locked notes close again when the app has been left (another app, or the screen turned off)
 * for longer than the chosen delay: the fingerprint is asked again.
 */
@Singleton
class AutoLock
  @Inject
  constructor(
    @ApplicationContext context: Context,
  ) {
    private val prefs = context.getSharedPreferences("security", Context.MODE_PRIVATE)
    private var leftAt: Long? = null

    private val _delayMinutes = MutableStateFlow(prefs.getInt(KEY_DELAY, DEFAULT_DELAY))

    /** 0: as soon as the app is left. */
    val delayMinutes: StateFlow<Int> = _delayMinutes.asStateFlow()

    private val _epoch = MutableStateFlow(0)

    /** Changes each time the open notes must lock again. */
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    fun setDelay(minutes: Int) {
      prefs.edit { putInt(KEY_DELAY, minutes) }
      _delayMinutes.value = minutes
    }

    fun onLeave(now: Long) {
      leftAt = now
    }

    fun onReturn(now: Long) {
      val left = leftAt ?: return
      leftAt = null
      if (shouldLock(left, now, _delayMinutes.value)) _epoch.value += 1
    }

    companion object {
      const val DEFAULT_DELAY = 1
      val CHOICES = listOf(0, 1, 5, 15)
      private const val KEY_DELAY = "lock_delay_minutes"
      private const val MINUTE_MS = 60_000L

      /** Away for at least [delayMinutes] (any time at all for 0). */
      fun shouldLock(
        leftAt: Long,
        now: Long,
        delayMinutes: Int,
      ): Boolean = now - leftAt >= delayMinutes * MINUTE_MS
    }
  }
