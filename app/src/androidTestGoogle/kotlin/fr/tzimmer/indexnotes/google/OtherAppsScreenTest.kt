package fr.tzimmer.indexnotes.google

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.apps.OtherApp
import fr.tzimmer.indexnotes.data.apps.OtherAppState
import fr.tzimmer.indexnotes.data.apps.OtherApps
import fr.tzimmer.indexnotes.data.update.UpdateProblem
import fr.tzimmer.indexnotes.ui.about.OtherAppsSection
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** « Mes autres applications », as TalkBack finds it. */
@RunWith(AndroidJUnit4::class)
class OtherAppsScreenTest {
  @get:Rule
  val rule = createComposeRule()

  private val done = mutableListOf<String>()

  private inner class FakeApps(
    override val installsThem: Boolean,
  ) : OtherApps {
    override val states = MutableStateFlow<Map<OtherApp, OtherAppState>>(OtherApp.entries.associateWith { OtherAppState.Absent })

    fun put(
      app: OtherApp,
      state: OtherAppState,
    ) {
      states.value += app to state
    }

    override fun refresh() = Unit

    override fun mayInstall() = true

    override fun look(app: OtherApp) = put(app, OtherAppState.Found(15_000_000))

    override fun giveUp(app: OtherApp) = put(app, OtherAppState.Absent)

    override fun install(app: OtherApp) {
      done += "install ${app.label}"
      put(app, OtherAppState.Downloading(0))
    }

    override fun cancel() {
      done += "cancel"
    }
  }

  private fun show(apps: OtherApps) =
    rule.setContent {
      IndexNotesTheme {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) { OtherAppsSection(apps) { done += "page $it" } }
      }
    }

  @Test
  fun eachButtonSaysItsAppAndAsksBeforeDownloading() {
    rule.enableAccessibilityChecks()
    val apps = FakeApps(installsThem = true)
    show(apps)
    rule.onNodeWithText("XFiles").assertIsDisplayed()
    rule.onNodeWithContentDescription("Installer, Lisio").performScrollTo().performClick()
    rule.onNodeWithText("Installer Lisio ?").assertIsDisplayed()
    assertEquals(emptyList<String>(), done)
    rule.onNodeWithText("Annuler").performClick()
    rule.onNodeWithText("Installer Lisio ?").assertDoesNotExist()
    rule.onNodeWithContentDescription("Installer, Lisio").performScrollTo().performClick()
    rule.onNode(hasText("Installer") and hasAnyAncestor(isDialog())).performClick()
    assertEquals(listOf("install Lisio"), done)
    // one at a time
    rule.onNodeWithContentDescription("Installer, XFiles").performScrollTo().assertIsNotEnabled()
    rule.onNodeWithContentDescription("Annuler le téléchargement, Lisio").performScrollTo().performClick()
    assertEquals(listOf("install Lisio", "cancel"), done)
  }

  @Test
  fun anInstalledAppOpensAndAFailureOffersThePage() {
    val apps = FakeApps(installsThem = true)
    apps.put(OtherApp.XFILES, OtherAppState.Installed)
    apps.put(OtherApp.JELLYACCESS, OtherAppState.Failed(UpdateProblem.NOT_OURS))
    show(apps)
    rule.onNodeWithContentDescription("Ouvrir, XFiles").assertExists()
    rule.onNodeWithContentDescription("Installer, XFiles").assertDoesNotExist()
    rule.onNodeWithContentDescription("Voir la page, JellyAccess").performScrollTo().performClick()
    assertEquals(listOf("page " + OtherApp.JELLYACCESS.page), done)
  }

  @Test
  fun theLibreVersionOnlyOpensThePages() {
    show(FakeApps(installsThem = false))
    rule.onNodeWithContentDescription("Installer, Lisio").assertDoesNotExist()
    rule.onNodeWithContentDescription("Voir la page, Lisio").performScrollTo().performClick()
    assertEquals(listOf("page " + OtherApp.LISIO.page), done)
  }
}
