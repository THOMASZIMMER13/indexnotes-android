package fr.tzimmer.indexnotes.data.whisper

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Receives a Whisper model, even with the app closed: waits for the Wi-Fi (unless mobile data is
 * allowed) and, interrupted, goes on where it stopped.
 */
class WhisperDownloadWorker(
  context: Context,
  params: WorkerParameters,
) : CoroutineWorker(context, params) {
  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface Dependencies {
    fun whisperModels(): WhisperModels
  }

  override suspend fun doWork(): Result {
    val model = WhisperModel.entries.firstOrNull { it.name == inputData.getString(KEY_MODEL) } ?: return Result.failure()
    val models = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).whisperModels()
    return try {
      models.fetch(model)
      Result.success()
    } catch (error: NoSpace) {
      models.failed(model, error.message.orEmpty())
      Result.failure()
    } catch (error: IOException) {
      if (runAttemptCount < MAX_ATTEMPTS) {
        models.waiting(model)
        Result.retry()
      } else {
        models.failed(model, error.message ?: error.javaClass.simpleName)
        Result.failure()
      }
    }
  }

  companion object {
    private const val KEY_MODEL = "model"
    private const val MAX_ATTEMPTS = 10
    private const val BACKOFF_SECONDS = 20L

    private fun nameOf(model: WhisperModel) = "indexnotes-whisper-${model.name}"

    fun start(
      context: Context,
      model: WhisperModel,
      mobileData: Boolean,
    ) {
      val network = if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
      val request =
        OneTimeWorkRequestBuilder<WhisperDownloadWorker>()
          .setInputData(workDataOf(KEY_MODEL to model.name))
          .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
          .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_SECONDS, TimeUnit.SECONDS)
          .build()
      WorkManager.getInstance(context).enqueueUniqueWork(nameOf(model), ExistingWorkPolicy.REPLACE, request)
    }

    fun stop(
      context: Context,
      model: WhisperModel,
    ) {
      WorkManager.getInstance(context).cancelUniqueWork(nameOf(model))
    }
  }
}
