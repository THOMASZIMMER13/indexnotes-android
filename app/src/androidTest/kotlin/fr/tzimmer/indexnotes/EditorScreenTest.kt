package fr.tzimmer.indexnotes

import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The editor as TalkBack and a keyboard find it. */
@RunWith(AndroidJUnit4::class)
class EditorScreenTest {
  @get:Rule
  val rule = createAndroidComposeRule<MainActivity>()

  @Before
  fun openANewNote() {
    rule.enableAccessibilityChecks()
    rule.onNodeWithContentDescription("Nouvelle note").performClick()
    waitFor("Texte de la note")
  }

  private fun waitFor(text: String) = rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

  private fun top(text: String) =
    rule
      .onAllNodesWithText(text)
      .fetchSemanticsNodes()
      .minOf { it.positionInRoot.y }

  @Test
  fun theTextComesRightAfterTheTitleThenTheTools() {
    val order = listOf("Titre", "Texte de la note", "Outils", "Dicter", "Pièces jointes : aucune").map { top(it) }
    assertTrue(order.toString(), order == order.sorted())
  }

  @Test
  fun theShortcutsWorkFromTheTextWithoutWritingInIt() {
    rule.onNodeWithText("Texte de la note").performClick()
    rule.onNodeWithText("Texte de la note").performTextInput("Pain")
    press(KeyEvent.KEYCODE_K)
    waitFor("Commandes")
    rule.onNodeWithText("Pain", substring = true).assertExists()
  }

  private fun press(code: Int) {
    val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    val now = SystemClock.uptimeMillis()
    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
      InstrumentationRegistry
        .getInstrumentation()
        .sendKeySync(KeyEvent(now, now, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
    }
  }

  private companion object {
    const val WAIT_MS = 5_000L
  }
}
