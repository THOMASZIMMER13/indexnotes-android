package fr.tzimmer.indexnotes.google

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import java.io.File
import java.io.IOException
import javax.inject.Inject

class AndroidInstaller
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
  ) : UpdateInstaller {
    override fun refusalOf(apk: File): UpdateProblem? = refusal(identityOf(context, apk), installedIdentity(context))

    override fun install(apk: File) {
      val installer = context.packageManager.packageInstaller
      // an earlier question left without an answer
      installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
      val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
      params.setAppPackageName(context.packageName)
      params.setSize(apk.length())
      val id = installer.createSession(params)
      try {
        installer.openSession(id).use { session ->
          session.openWrite("IndexNotes.apk", 0, apk.length()).use { output ->
            apk.inputStream().use { it.copyTo(output) }
            session.fsync(output)
          }
          // Android completes the answer with its result: the only reason why it can be changed
          val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
          val answer = Intent(context, UpdateReceiver::class.java).setPackage(context.packageName)
          val pending = PendingIntent.getBroadcast(context, id, answer, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
          session.commit(pending.intentSender)
        }
      } catch (error: IOException) {
        runCatching { installer.abandonSession(id) }
        throw error
      }
    }
  }

/** What Android answers about an installation: first its question to show, then the result. */
class UpdateReceiver : BroadcastReceiver() {
  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface Dependencies {
    fun updates(): GitHubUpdates
  }

  override fun onReceive(
    context: Context,
    intent: Intent,
  ) {
    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
        context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      }

      PackageInstaller.STATUS_SUCCESS -> {
        Unit
      }

      else -> {
        val updates = EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java).updates()
        updates.onInstallEnded(
          cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED,
          reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
        )
      }
    }
  }
}
