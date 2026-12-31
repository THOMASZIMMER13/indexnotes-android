package fr.tzimmer.indexnotes.google

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.tzimmer.indexnotes.data.update.AppRelease
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme
import fr.tzimmer.indexnotes.ui.update.UpdateDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The question before an update, as TalkBack finds it. */
@RunWith(AndroidJUnit4::class)
class UpdateDialogTest {
  @get:Rule
  val rule = createComposeRule()

  private val release = AppRelease("0.3.1", listOf("Première nouveauté", "Deuxième nouveauté"), "", 14_000_000, "")
  private val done = mutableListOf<String>()

  private fun show(allowed: Boolean) =
    rule.setContent {
      IndexNotesTheme {
        UpdateDialog(
          release = release,
          mayInstall = { allowed },
          onInstall = { done += "install" },
          onLater = { done += "later" },
          onDismiss = { done += "dismiss" },
        )
      }
    }

  @Test
  fun theNewsAreReadLineByLineThenInstalled() {
    rule.enableAccessibilityChecks()
    show(allowed = true)
    rule.onNodeWithText("La version 0.3.1 est disponible").assertIsDisplayed()
    release.notes.forEach { rule.onNodeWithText(it).assertIsDisplayed() }
    rule.onNodeWithText("Mettre à jour").performClick()
    assertEquals(listOf("install"), done)
  }

  @Test
  fun withoutThePermissionItIsExplainedFirst() {
    show(allowed = false)
    rule.onNodeWithText("Mettre à jour").performClick()
    rule.onNodeWithText("Autoriser l'installation").assertIsDisplayed()
    rule.onNodeWithText("Annuler").performClick()
    rule.onNodeWithText("Plus tard").performClick()
    assertEquals(listOf("later"), done)
  }
}
