package fr.tzimmer.indexnotes.google

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What Android really says of an APK file: the app itself, then its tests, which are another app. */
@RunWith(AndroidJUnit4::class)
class ApkCheckTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val installer = AndroidInstaller(context)

  @Test
  fun theFileOfTheAppIsRecognizedWithItsSignature() {
    val read = requireNotNull(identityOf(context, File(context.packageCodePath)))
    val installed = installedIdentity(context)
    assertTrue(installed.signers.isNotEmpty())
    assertEquals(installed, read)
    assertNull(refusal(read.copy(code = read.code + 1), installed))
    // the same number: nothing to install
    assertEquals(UpdateProblem.NOT_NEWER, installer.refusalOf(File(context.packageCodePath)))
  }

  @Test
  fun anotherAppOrADamagedFileIsRefused() {
    val tests = InstrumentationRegistry.getInstrumentation().context.packageCodePath
    assertEquals(UpdateProblem.NOT_OURS, installer.refusalOf(File(tests)))
    val damaged = File(context.cacheDir, "abime.apk").apply { writeText("pas un APK") }
    assertEquals(UpdateProblem.DAMAGED, installer.refusalOf(damaged))
    damaged.delete()
  }
}
