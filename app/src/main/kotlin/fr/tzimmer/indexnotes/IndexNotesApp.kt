package fr.tzimmer.indexnotes

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Le point d'entrée de l'app : Hilt y prépare les dépendances ; à chaque ouverture,
 * « Supprimés récemment » est vidé de ce qui a plus de 30 jours, puis la synchronisation démarre.
 */
@HiltAndroidApp
class IndexNotesApp : Application() {
  @Inject lateinit var sync: DriveSyncManager

  @Inject lateinit var repository: NotesRepository

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onCreate() {
    super.onCreate()
    scope.launch {
      repository.purgeExpired()
      sync.start()
    }
  }
}
