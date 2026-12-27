package fr.tzimmer.indexnotes.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.crypto.KeystoreBox
import fr.tzimmer.indexnotes.data.crypto.SecretBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Where the weekly backup stands. */
data class AutoBackupState(
  val folder: Uri? = null,
  val enabled: Boolean = false,
  val lastAt: Long? = null,
  val lastError: String? = null,
  // the file is encrypted with the user's password
  val protected: Boolean = false,
)

/**
 * The weekly ZIP backup, in a folder the user picks (on the phone, a memory card or a cloud
 * drive's folder). The last [KEEP] automatic backups are kept; manual ones are never touched.
 */
@Singleton
class AutoBackup
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
    private val backup: BackupManager,
  ) {
    private val prefs = context.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)

    private val box: SecretBox = KeystoreBox("indexnotes_backup")

    private val _state = MutableStateFlow(read())
    val state: StateFlow<AutoBackupState> = _state.asStateFlow()

    private fun read() =
      AutoBackupState(
        folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse),
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        lastAt = prefs.getLong(KEY_LAST, 0L).takeIf { it > 0 },
        lastError = prefs.getString(KEY_ERROR, null),
        protected = prefs.contains(KEY_PASSWORD),
      )

    /** The folder picked by the user: kept with a lasting permission, and the backup turned on. */
    fun setFolder(tree: Uri) {
      context.contentResolver.takePersistableUriPermission(
        tree,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
      )
      prefs.edit {
        putString(KEY_FOLDER, tree.toString())
        putBoolean(KEY_ENABLED, true)
      }
      _state.value = read()
      AutoBackupWorker.schedule(context, true)
    }

    fun setEnabled(enabled: Boolean) {
      prefs.edit { putBoolean(KEY_ENABLED, enabled) }
      _state.value = read()
      AutoBackupWorker.schedule(context, enabled && _state.value.folder != null)
    }

    /** The password that encrypts the next backups, kept sealed by the Keystore; empty: no longer encrypted. */
    fun setPassword(password: String) {
      prefs.edit { if (password.isEmpty()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, box.seal(password.toByteArray())) }
      _state.value = read()
    }

    /** One backup now; null when it worked, otherwise the reason. */
    suspend fun backupNow(): String? {
      val tree = _state.value.folder ?: return context.getString(R.string.auto_backup_no_folder)
      val resolver = context.contentResolver
      var created: Uri? = null
      val error =
        try {
          // a password that can no longer be read never gives a readable backup instead
          val password =
            prefs.getString(KEY_PASSWORD, null)?.let { sealed ->
              runCatching { String(box.open(sealed)) }.getOrNull()
                ?: throw BackupException(context.getString(R.string.auto_backup_password_lost))
            }
          val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
          val name = PREFIX + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(Date()) + if (password == null) PLAIN else SEALED
          val mime = if (password == null) "application/zip" else "application/octet-stream"
          val file = DocumentsContract.createDocument(resolver, dir, mime, name) ?: throw BackupException("The folder refused the file")
          created = file
          backup.export(file, context.getString(R.string.untitled_note), password)
          created = null
          prune(tree)
          null
        } catch (error: CancellationException) {
          created?.let { discard(it) }
          throw error
        } catch (error: Exception) {
          created?.let { discard(it) }
          error.message ?: error.javaClass.simpleName
        }
      prefs.edit {
        if (error == null) putLong(KEY_LAST, System.currentTimeMillis())
        putString(KEY_ERROR, error)
      }
      _state.value = read()
      return error
    }

    /** A backup that failed midway: its empty or cut file does not stay among the good ones. */
    private fun discard(file: Uri) {
      runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) }
    }

    /** Only the [KEEP] most recent automatic backups stay in the folder. */
    private fun prune(tree: Uri) {
      val resolver = context.contentResolver
      val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
      val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val ours = mutableListOf<Pair<String, String>>()
      resolver.query(children, projection, null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) {
          val name = cursor.getString(1).orEmpty()
          if (name.startsWith(PREFIX) && (name.endsWith(PLAIN) || name.endsWith(SEALED))) ours += cursor.getString(0) to name
        }
      }
      ours.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
        runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
      }
    }

    companion object {
      const val KEEP = 5
      private const val PREFIX = "IndexNotes-auto-"
      private const val PLAIN = ".zip"
      private const val SEALED = ".indexnotes"
      private const val KEY_PASSWORD = "sealed_password"
      private const val KEY_FOLDER = "folder"
      private const val KEY_ENABLED = "enabled"
      private const val KEY_LAST = "last_at"
      private const val KEY_ERROR = "last_error"
    }
  }

/** Once a week, when the battery and the storage are not low. */
class AutoBackupWorker(
  context: Context,
  params: WorkerParameters,
) : CoroutineWorker(context, params) {
  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface Dependencies {
    fun autoBackup(): AutoBackup
  }

  override suspend fun doWork(): Result {
    val autoBackup = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).autoBackup()
    if (autoBackup.state.value.enabled
        .not()
    ) {
      return Result.success()
    }
    return if (autoBackup.backupNow() == null) Result.success() else Result.retry()
  }

  companion object {
    private const val NAME = "indexnotes-weekly-backup"
    private const val DAYS = 7L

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
          .setRequiresBatteryNotLow(true)
          .setRequiresStorageNotLow(true)
          .build()
      val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(DAYS, TimeUnit.DAYS).setConstraints(constraints).build()
      workManager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
  }
}
