package fr.tzimmer.indexnotes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * L'écran principal, tel que TalkBack le trouve. Les vérifications d'accessibilité de Google
 * (Accessibility Test Framework) tournent à chaque action : libellés manquants, cibles de
 * moins de 48 dp, contraste insuffisant, éléments cliquables en double… font échouer le test.
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
  @get:Rule
  val rule = createAndroidComposeRule<MainActivity>()

  @Before
  fun checks() {
    rule.enableAccessibilityChecks()
  }

  @Test
  fun homeShowsItsSectionsAndItsControls() {
    rule.onNodeWithText("Toutes les notes").assertIsDisplayed()
    rule.onNodeWithContentDescription("Nouveau dossier").assertIsDisplayed()
    rule.onNodeWithContentDescription("Nouvelle note").assertIsDisplayed()
    rule.onNodeWithText("Modifier").assertIsDisplayed()
  }

  @Test
  fun aFolderIsCreatedFromTheTopBar() {
    rule.onNodeWithContentDescription("Nouveau dossier").performClick()
    rule.onNodeWithText("Nom du dossier").performTextInput("Projets")
    rule.onNodeWithText("Créer").performClick()

    // la ligne du dossier, par son libellé TalkBack (« Projets, 0 notes ») : le message annoncé
    // « Dossier « Projets » créé » contient aussi le nom
    rule.onNodeWithContentDescription("Projets, ", substring = true).assertIsDisplayed()
  }
}
