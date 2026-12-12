package fr.tzimmer.indexnotes.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import fr.tzimmer.indexnotes.ui.editor.EditorScreen
import fr.tzimmer.indexnotes.ui.home.HomeScreen
import fr.tzimmer.indexnotes.ui.log.LogScreen
import fr.tzimmer.indexnotes.ui.notes.NotesScreen
import fr.tzimmer.indexnotes.ui.trash.TrashScreen

/** « all » : la liste « Toutes les notes » plutôt qu'un dossier. */
const val ALL_NOTES = "all"

object Routes {
  const val HOME = "home"
  const val NOTES = "notes/{folderId}"
  const val EDITOR = "editor/{noteId}"
  const val TRASH = "trash"
  const val LOG = "log"

  fun notes(folderId: String?) = "notes/${folderId ?: ALL_NOTES}"

  fun editor(noteId: String) = "editor/$noteId"
}

/** Les trois écrans : dossiers, notes d'un dossier (ou toutes), éditeur. */
@Composable
fun AppNavHost() {
  val navController = rememberNavController()

  NavHost(navController = navController, startDestination = Routes.HOME) {
    composable(Routes.HOME) {
      HomeScreen(
        onOpenFolder = { navController.navigate(Routes.notes(it)) },
        onOpenNote = { navController.navigate(Routes.editor(it)) },
        onOpenTrash = { navController.navigate(Routes.TRASH) },
        onOpenLog = { navController.navigate(Routes.LOG) },
      )
    }

    composable(Routes.LOG) {
      LogScreen(onBack = { navController.popBackStack() })
    }

    composable(Routes.TRASH) {
      TrashScreen(onBack = { navController.popBackStack() })
    }

    composable(
      Routes.NOTES,
      arguments = listOf(navArgument("folderId") { type = NavType.StringType }),
    ) {
      NotesScreen(
        onBack = { navController.popBackStack() },
        onOpenNote = { navController.navigate(Routes.editor(it)) },
      )
    }

    composable(
      Routes.EDITOR,
      arguments = listOf(navArgument("noteId") { type = NavType.StringType }),
    ) {
      EditorScreen(onBack = { navController.popBackStack() })
    }
  }
}
