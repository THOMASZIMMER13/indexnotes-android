package fr.tzimmer.indexnotes.google

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.data.update.AppUpdates
import fr.tzimmer.indexnotes.data.update.UpdateState
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme
import fr.tzimmer.indexnotes.ui.update.UpdateCard
import fr.tzimmer.indexnotes.ui.update.UpdateSection
import fr.tzimmer.indexnotes.ui.update.UpdateViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** An update found is proposed with « Mettre à jour », without the user having to look for a button. */
@RunWith(AndroidJUnit4::class)
class UpdateProposalTest {
  @get:Rule
  val rule = createComposeRule()

  private val release = AppRelease("0.4.0", listOf("Une nouveauté"), "", 14_000_000, "")

  private inner class FakeUpdates : AppUpdates {
    val done = mutableListOf<String>()
    override val available = true
    override val state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val automatic = MutableStateFlow(true)
    override val putOff = MutableStateFlow<String?>(null)
    override val proposed = MutableStateFlow<AppRelease?>(null)

    override fun proposalAnswered() {
      proposed.value = null
    }

    override fun setAutomatic(enabled: Boolean) = Unit

    override fun onOpened() = check()

    override fun check() {
      state.value = UpdateState.Available(release)
      proposed.value = release
    }

    override fun putOff(release: AppRelease) {
      putOff.value = release.version
    }

    override fun mayInstall() = true

    override fun install(release: AppRelease) {
      done += release.version
    }

    override fun cancel() = Unit
  }

  private val updates = FakeUpdates()
  private val model = UpdateViewModel(updates)

  @Test
  fun atTheOpeningTheWindowComesByItself() {
    rule.enableAccessibilityChecks()
    rule.setContent { IndexNotesTheme { UpdateCard(model) } }
    rule.runOnIdle { updates.onOpened() }
    rule.onNodeWithText("La version 0.4.0 est disponible").assertIsDisplayed()
    rule.onNodeWithText("Mettre à jour").performClick()
    assertEquals(listOf("0.4.0"), updates.done)
    rule.onNodeWithText("La version 0.4.0 est disponible").assertDoesNotExist()
  }

  @Test
  fun putOffItIsNoLongerOnTheHomeScreen() {
    rule.setContent { IndexNotesTheme { UpdateCard(model) } }
    rule.runOnIdle { updates.onOpened() }
    rule.onNodeWithText("Plus tard").performClick()
    rule.onNodeWithText("Mettre à jour vers la version 0.4.0").assertDoesNotExist()
  }

  @Test
  fun askedInTheSettingsTheWindowOpensAndTheButtonStaysJustAfter() {
    rule.setContent {
      IndexNotesTheme {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) { UpdateSection(model) }
      }
    }
    rule.onNodeWithText("Rechercher une mise à jour").performScrollTo().performClick()
    rule.onNodeWithText("La version 0.4.0 est disponible").assertIsDisplayed()
    rule.onNodeWithText("Plus tard").performClick()
    val check = rule.onNodeWithText("Rechercher une mise à jour").getUnclippedBoundsInRoot()
    val install = rule.onNodeWithText("Mettre à jour vers la version 0.4.0").getUnclippedBoundsInRoot()
    assertTrue(install.top >= check.bottom)
    rule.onNodeWithText("Mettre à jour vers la version 0.4.0").performScrollTo().performClick()
    rule.onNodeWithText("Mettre à jour").performClick()
    assertEquals(listOf("0.4.0"), updates.done)
  }
}
