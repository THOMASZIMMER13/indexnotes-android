package fr.tzimmer.indexnotes.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/**
 * The background sync, every [INTERVAL_MINUTES] minutes, even with the app closed: only with a
 * network, and not when the battery is low. It goes through the same lock as the syncs started
 * from the app, so two syncs never run at once.
 */
class BackgroundSyncWorker(
  context: Context,
  params: WorkerParameters,
) : CoroutineWorker(context, params) {
  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface Dependencies {
    fun syncManager(): DriveSyncManager
  }

  override suspend fun doWork(): Result {
    val manager = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).syncManager()
    return if (manager.syncInBackground()) Result.success() else Result.retry()
  }

  companion object {
    const val INTERVAL_MINUTES = 15L
    private const val NAME = "indexnotes-background-sync"

    /** Starts the periodic sync, or stops it when [enabled] is false. */
    fun schedule(
      context: Context,
      enabled: Boolean,
    ) {
      val workManager = WorkManager.getInstance(context)
      if (enabled.not()) {
        workManager.cancelUniqueWork(NAME)
        return
      }
      val constraints =
        Constraints
          .Builder()
          .setRequiredNetworkType(NetworkType.CONNECTED)
          .setRequiresBatteryNotLow(true)
          .build()
      val request =
        PeriodicWorkRequestBuilder<BackgroundSyncWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
          .setConstraints(constraints)
          .build()
      workManager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
  }
}
