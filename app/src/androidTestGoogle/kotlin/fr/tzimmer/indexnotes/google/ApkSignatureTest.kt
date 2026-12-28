package fr.tzimmer.indexnotes.google

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What Android says of an APK whose key was changed, like JellyAccess, and of one without a
 * signature. Android 9 answers differently from the later ones: signature.yml runs this there.
 * The two files come from tools/ci/make-signature-apks.sh, with keys made for them and erased.
 */
@RunWith(AndroidJUnit4::class)
class ApkSignatureTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val rotated = copyOf("rotated.apk")
  private val unsigned = copyOf("unsigned.apk")

  private fun copyOf(name: String): File {
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    val file = File(context.cacheDir, name)
    assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
    return file
  }

  @After
  fun erase() {
    rotated.delete()
    unsigned.delete()
  }

  /** Otherwise the other tests would prove nothing. */
  @Test
  fun theTestFileReallyChangedItsKey() {
    @Suppress("DEPRECATION")
    val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    val signing = requireNotNull(context.packageManager.getPackageArchiveInfo(rotated.path, flags)?.signingInfo)
    assertEquals(listOf(FIRST_KEY, SECOND_KEY), signing.signingCertificateHistory.map { sha256Hex(it.toByteArray()) })
  }

  @Test
  fun afterAKeyChangeOnlyTheNewKeyIsRead() {
    assertEquals(ApkIdentity(APP, 7, setOf(SECOND_KEY)), identityOf(context, rotated))
  }

  @Test
  fun afterAKeyChangeTheFileIsAcceptedForTheNewKeyOnly() {
    val read = identityOf(context, rotated)
    assertNull(refusal(read, ApkIdentity(APP, 6, setOf(SECOND_KEY))))
    assertEquals(UpdateProblem.NOT_OURS, refusal(read, ApkIdentity(APP, 6, setOf(FIRST_KEY))))
    assertEquals(UpdateProblem.NOT_OURS, refusal(read, ApkIdentity(APP, 6, setOf(FIRST_KEY, SECOND_KEY))))
  }

  @Test
  fun aFileWithoutASignatureIsRefused() {
    val read = identityOf(context, unsigned)
    assertNotNull(refusal(read, ApkIdentity(APP, 6, setOf(SECOND_KEY))))
    assertNotNull(refusal(read, ApkIdentity(APP, 6, emptySet())))
    val installer = AndroidInstaller(context)
    assertNotNull(installer.refusalOf(unsigned))
    OtherApp.entries.forEach { assertNotNull(it.label, installer.refusalOf(unsigned, it)) }
  }

  private companion object {
    const val APP = "fr.tzimmer.indexnotes.essai"
    const val FIRST_KEY = "7cfb26c35726f4b424b26abc371956f371e0f650b1831ab1e3018bcd0d5a3519"
    const val SECOND_KEY = "f7f65c36a67bae3eef4aa4e16d7418c451b83cbacc38f454ccdf9810ec105128"
  }
}
