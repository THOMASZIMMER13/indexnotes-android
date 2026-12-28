package fr.tzimmer.indexnotes.google

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import java.io.File
import java.security.MessageDigest

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** What an APK says about itself. */
internal data class ApkIdentity(
  val app: String,
  val code: Long,
  /** SHA-256 of the certificates that signed it. */
  val signers: Set<String>,
)

/** Why [received] can't replace [installed]; null when it can. */
internal fun refusal(
  received: ApkIdentity?,
  installed: ApkIdentity,
): UpdateProblem? =
  when {
    received == null -> UpdateProblem.DAMAGED
    received.app != installed.app -> UpdateProblem.NOT_OURS
    received.signers.isEmpty() || received.signers != installed.signers -> UpdateProblem.NOT_OURS
    received.code <= installed.code -> UpdateProblem.NOT_NEWER
    else -> null
  }

/** Why [received] is not the [app] that was asked for; null when it is. */
internal fun refusal(
  received: ApkIdentity?,
  app: OtherApp,
): UpdateProblem? =
  when {
    received == null -> UpdateProblem.DAMAGED
    received.app != app.packageName || received.signers != setOf(app.signer) -> UpdateProblem.NOT_OURS
    else -> null
  }

// Android 9 reads the certificates of a file only when GET_SIGNATURES is asked for too. The
// "signatures" field itself is never used: after a key change, it holds the old certificate.
@Suppress("DEPRECATION")
private const val ARCHIVE_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES

internal fun identityOf(
  context: Context,
  apk: File,
): ApkIdentity? = context.packageManager.getPackageArchiveInfo(apk.path, ARCHIVE_FLAGS)?.let { identityOf(it) }

internal fun installedIdentity(context: Context): ApkIdentity =
  identityOf(context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES))

private fun identityOf(info: PackageInfo) =
  ApkIdentity(
    app = info.packageName,
    code = info.longVersionCode,
    signers =
      info.signingInfo
        ?.apkContentsSigners
        .orEmpty()
        .map { sha256Hex(it.toByteArray()) }
        .toSet(),
  )
