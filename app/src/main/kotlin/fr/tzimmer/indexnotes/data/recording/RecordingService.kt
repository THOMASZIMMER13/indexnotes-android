package fr.tzimmer.indexnotes.data.recording

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.ui.navigation.LaunchAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the microphone on while a voice note is recorded, screen off included (Android mutes it
 * otherwise). Its notification says that it records, opens the note, and has a button to stop.
 */
@AndroidEntryPoint
class RecordingService : Service() {
  @Inject lateinit var recorder: VoiceRecorder

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(
    intent: Intent?,
    flags: Int,
    startId: Int,
  ): Int {
    if (intent?.action == ACTION_STOP) {
      scope.launch { recorder.stop() }
      return START_NOT_STICKY
    }
    val recording = recorder.current.value
    try {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(recording), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    } catch (error: RuntimeException) {
      // refused by Android: the recording goes on while the app is in front
      stopSelf()
      return START_NOT_STICKY
    }
    scope.launch {
      recorder.current.first { it == null }
      ServiceCompat.stopForeground(this@RecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  private fun notification(recording: Recording?): android.app.Notification {
    val manager = getSystemService(NotificationManager::class.java)
    // low: shown and read on demand, without a sound that would go in the recording
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW),
    )
    val stop =
      PendingIntent.getService(
        this,
        0,
        Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val builder =
      NotificationCompat
        .Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_reminder)
        .setContentTitle(getString(R.string.recording_notification))
        .setOngoing(true)
        .setUsesChronometer(true)
        .setWhen(recording?.startedAt ?: System.currentTimeMillis())
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, getString(R.string.recording_stop), stop)
    if (recording != null) {
      builder.setContentIntent(
        PendingIntent.getActivity(
          this,
          recording.noteId.hashCode(),
          LaunchAction.openNoteIntent(this, recording.noteId),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ),
      )
    }
    return builder.build()
  }

  private companion object {
    const val ACTION_STOP = "fr.tzimmer.indexnotes.STOP_RECORDING"
    const val CHANNEL_ID = "recording"
    const val NOTIFICATION_ID = 41
  }
}
