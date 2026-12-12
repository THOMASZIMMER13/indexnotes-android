package fr.tzimmer.indexnotes

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import javax.inject.Inject

/** Le point d'entrée de l'app : Hilt y prépare les dépendances ; la synchronisation démarre. */
@HiltAndroidApp
class IndexNotesApp : Application() {
  @Inject lateinit var sync: DriveSyncManager

  override fun onCreate() {
    super.onCreate()
    sync.start()
  }
}
