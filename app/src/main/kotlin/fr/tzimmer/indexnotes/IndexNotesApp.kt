package fr.tzimmer.indexnotes

import android.app.Application
import androidx.glance.appwidget.updateAll
import dagger.hilt.android.HiltAndroidApp
import fr.tzimmer.indexnotes.data.backup.AutoBackup
import fr.tzimmer.indexnotes.data.backup.AutoBackupWorker
import fr.tzimmer.indexnotes.data.recording.VoiceRecorder
import fr.tzimmer.indexnotes.data.reminders.ReminderScheduler
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.BackgroundSyncWorker
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import fr.tzimmer.indexnotes.data.sync.SyncPreferences
import fr.tzimmer.indexnotes.ui.widget.NotesWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Le point d'entrée de l'app : Hilt y prépare les dépendances ; à chaque ouverture,
 * « Supprimés récemment » est vidé de ce qui a plus de 30 jours, puis la synchronisation démarre.
 * Le widget suit les notes épinglées.
 */
@HiltAndroidApp
class IndexNotesApp : Application() {
  @Inject lateinit var sync: DriveSyncManager

  @Inject lateinit var repository: NotesRepository

  @Inject lateinit var syncPreferences: SyncPreferences

  @Inject lateinit var reminders: ReminderScheduler

  @Inject lateinit var autoBackup: AutoBackup

  @Inject lateinit var recorder: VoiceRecorder

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    BackgroundSyncWorker.schedule(this, syncPreferences.backgroundEnabled)
    autoBackup.state.value.let { AutoBackupWorker.schedule(this, it.enabled && it.folder != null) }
    scope.launch {
      repository.purgeExpired()
      recorder.recover()
      sync.start()
    }

    // le widget se redessine quand une note est épinglée, désépinglée, renommée ou supprimée
    scope.launch {
      repository.notes
        .map { notes -> notes.filter { it.pinned }.map { Triple(it.id, it.title, it.body.take(PREVIEW)) } }
        .distinctUntilChanged()
        .drop(1)
        .collect { runCatching { NotesWidget().updateAll(this@IndexNotesApp) } }
    }

    // les rappels : les alarmes suivent les notes, y compris celles reçues d'un autre appareil
    scope.launch {
      repository.notes
        .map { notes -> notes.mapNotNull { note -> note.reminderAt?.let { note.id to it } }.toMap() }
        .distinctUntilChanged()
        .collect { reminders.reconcile(it) }
    }
  }

  private companion object {
    // assez pour suivre un titre tiré de la première ligne
    const val PREVIEW = 80
  }
}
