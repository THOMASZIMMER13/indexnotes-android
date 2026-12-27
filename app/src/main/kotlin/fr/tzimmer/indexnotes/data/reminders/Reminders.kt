package fr.tzimmer.indexnotes.data.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.domain.excerpt
import fr.tzimmer.indexnotes.ui.navigation.LaunchAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The reminders of the notes, as Android alarms. The notes hold the truth (synced with Drive):
 * [reconcile] makes the alarms match them, on each change and after a restart of the phone.
 */
@Singleton
class ReminderScheduler
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
  ) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))

    /** The reminders ring on this device; off, they still ring on the others. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(enabled: Boolean) {
      prefs.edit { putBoolean(KEY_ENABLED, enabled) }
      _enabled.value = enabled
    }

    /** [reminders]: note id to moment. A missed reminder (phone off) rings right away. */
    fun reconcile(all: Map<String, Long>) {
      val reminders = if (_enabled.value) all else emptyMap()
      val scheduled = prefs.getStringSet(KEY_SCHEDULED, emptySet()).orEmpty()
      (scheduled - reminders.keys).forEach { alarms.cancel(pending(it)) }
      val soon = System.currentTimeMillis() + MIN_DELAY_MS
      reminders.forEach { (id, at) -> schedule(id, maxOf(at, soon)) }
      prefs.edit { putStringSet(KEY_SCHEDULED, reminders.keys.toSet()) }
    }

    /** Exact when the phone allows it, otherwise within a few minutes (battery saving). */
    private fun schedule(
      id: String,
      at: Long,
    ) {
      val intent = pending(id)
      val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
      if (exact) {
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
      } else {
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
      }
    }

    private fun pending(id: String): PendingIntent =
      PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java)
          .setData(Uri.parse("indexnotes://reminder/$id"))
          .putExtra(EXTRA_NOTE_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    /** Puts the alarms back in line with the notes (after a restart of the phone). */
    suspend fun reconcileFrom(repository: NotesRepository) {
      reconcile(
        repository.notes
          .first()
          .mapNotNull { note -> note.reminderAt?.let { note.id to it } }
          .toMap(),
      )
    }

    companion object {
      const val EXTRA_NOTE_ID = "noteId"
      const val CHANNEL_ID = "reminders"
      private const val KEY_ENABLED = "enabled"
      private const val KEY_SCHEDULED = "scheduled"
      private const val MIN_DELAY_MS = 1_000L
    }
  }

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReminderDependencies {
  fun repository(): NotesRepository

  fun scheduler(): ReminderScheduler
}

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Runs [block] off the main thread, keeping the broadcast alive until it is done. */
private fun BroadcastReceiver.work(
  context: Context,
  block: suspend (ReminderDependencies) -> Unit,
) {
  val result = goAsync()
  val dependencies = EntryPointAccessors.fromApplication(context.applicationContext, ReminderDependencies::class.java)
  receiverScope.launch {
    try {
      block(dependencies)
    } finally {
      result.finish()
    }
  }
}

/**
 * A reminder rings: a notification that opens the note (a locked note asks for the fingerprint
 * as usual, and its text is never shown). The reminder is then removed from the note.
 */
class ReminderReceiver : BroadcastReceiver() {
  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    val id = intent.getStringExtra(ReminderScheduler.EXTRA_NOTE_ID) ?: return
    work(context) { dependencies ->
      val note =
        dependencies
          .repository()
          .notes
          .first()
          .firstOrNull { it.id == id } ?: return@work
      val at = note.reminderAt ?: return@work
      // the phone itself is locked: the title of a locked note is not shown to whoever is there
      val hidden = note.locked && context.getSystemService(KeyguardManager::class.java).isDeviceLocked
      val title =
        if (hidden) {
          context.getString(
            R.string.reminder_locked_note,
          )
        } else {
          displayTitle(note, context.getString(R.string.untitled_note))
        }
      notify(context, id, title, excerpt(note))
      dependencies.repository().clearReminder(id, at)
    }
  }

  // the permission is checked just above, on Android 13 and later
  @SuppressLint("MissingPermission")
  private fun notify(
    context: Context,
    id: String,
    title: String,
    text: String,
  ) {
    val allowed =
      Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    if (allowed.not()) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(ReminderScheduler.CHANNEL_ID, context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_HIGH),
    )
    val open =
      PendingIntent.getActivity(
        context,
        id.hashCode(),
        LaunchAction.openNoteIntent(context, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val notification =
      NotificationCompat
        .Builder(context, ReminderScheduler.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_reminder)
        .setContentTitle(context.getString(R.string.reminder_notification_title, title))
        .setContentText(text.ifEmpty { context.getString(R.string.reminder_notification_text) })
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(open)
        .setAutoCancel(true)
        .build()
    NotificationManagerCompat.from(context).notify(id.hashCode(), notification)
  }
}

/** After a restart of the phone (or an update of the app), the alarms are set again. */
class ReminderBootReceiver : BroadcastReceiver() {
  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    work(context) { dependencies -> dependencies.scheduler().reconcileFrom(dependencies.repository()) }
  }
}
