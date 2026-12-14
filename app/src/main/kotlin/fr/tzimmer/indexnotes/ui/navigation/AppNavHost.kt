package fr.tzimmer.indexnotes.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.Command
import fr.tzimmer.indexnotes.ui.common.CommandPalette
import fr.tzimmer.indexnotes.ui.common.rememberAnnouncer
import fr.tzimmer.indexnotes.ui.editor.EditorScreen
import fr.tzimmer.indexnotes.ui.home.HomeScreen
import fr.tzimmer.indexnotes.ui.log.LogScreen
import fr.tzimmer.indexnotes.ui.notes.NotesScreen
import fr.tzimmer.indexnotes.ui.settings.SettingsScreen
import fr.tzimmer.indexnotes.ui.share.ShareDialog
import fr.tzimmer.indexnotes.ui.tasks.TasksScreen
import fr.tzimmer.indexnotes.ui.trash.TrashScreen
import kotlinx.coroutines.launch

/** « all » : la liste « Toutes les notes » plutôt qu'un dossier. */
const val ALL_NOTES = "all"

object Routes {
  const val HOME = "home"
  const val NOTES = "notes/{folderId}"
  const val EDITOR = "editor/{noteId}"
  const val TRASH = "trash"
  const val LOG = "log"
  const val SETTINGS = "settings"
  const val TASKS = "tasks"

  fun notes(folderId: String?) = "notes/${folderId ?: ALL_NOTES}"

  fun editor(noteId: String) = "editor/$noteId"
}

/** Les trois écrans : dossiers, notes d'un dossier (ou toutes), éditeur. */
@Composable
fun AppNavHost(
  launchAction: LaunchAction? = null,
  onLaunchActionHandled: () -> Unit = {},
  command: Command? = null,
  onCommandHandled: () -> Unit = {},
  launchViewModel: LaunchViewModel = hiltViewModel(),
) {
  val navController = rememberNavController()
  val announce = rememberAnnouncer()
  val resources = LocalResources.current
  // text received from another app: the dialog stays until a choice is made
  var sharing by rememberSaveable { mutableStateOf<LaunchAction.Share?>(null) }
  var palette by rememberSaveable { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val run: (Command) -> Unit = { action ->
    palette = false
    when (action) {
      Command.PALETTE -> palette = true
      Command.NEW_NOTE -> scope.launch { navController.navigate(Routes.editor(launchViewModel.createNote())) }
      Command.ALL_NOTES -> navController.navigate(Routes.notes(null))
      Command.TASKS -> navController.navigate(Routes.TASKS)
      Command.HOME -> navController.popBackStack(Routes.HOME, inclusive = false)
      Command.SETTINGS -> navController.navigate(Routes.SETTINGS)
      Command.TRASH -> navController.navigate(Routes.TRASH)
      Command.LOG -> navController.navigate(Routes.LOG)
    }
    Unit
  }

  LaunchedEffect(command) {
    command?.let(run)
    onCommandHandled()
  }

  // un raccourci ou le widget : l'éditeur s'ouvre par-dessus l'écran principal, comme d'habitude
  LaunchedEffect(launchAction) {
    when (val action = launchAction) {
      null -> {
        return@LaunchedEffect
      }

      LaunchAction.NewNote -> {
        navController.navigate(Routes.editor(launchViewModel.createNote()))
      }

      is LaunchAction.OpenNote -> {
        navController.navigate(Routes.editor(action.noteId))
      }

      is LaunchAction.Share -> {
        sharing = action
      }

      is LaunchAction.JoinShare -> {
        launchViewModel.joinShare(action.fileId) { name, error ->
          announce(
            if (name != null) {
              resources.getString(R.string.share_joined, name)
            } else {
              resources.getString(R.string.share_failed, error.orEmpty())
            },
          )
        }
      }
    }
    onLaunchActionHandled()
  }

  NavHost(navController = navController, startDestination = Routes.HOME) {
    composable(Routes.HOME) {
      HomeScreen(
        onOpenFolder = { navController.navigate(Routes.notes(it)) },
        onOpenNote = { navController.navigate(Routes.editor(it)) },
        onOpenTrash = { navController.navigate(Routes.TRASH) },
        onOpenLog = { navController.navigate(Routes.LOG) },
        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
        onOpenTasks = { navController.navigate(Routes.TASKS) },
        onOpenPalette = { palette = true },
      )
    }

    composable(Routes.SETTINGS) {
      SettingsScreen(onBack = { navController.popBackStack() })
    }

    composable(Routes.TASKS) {
      TasksScreen(
        onBack = { navController.popBackStack() },
        onOpenNote = { navController.navigate(Routes.editor(it)) },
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
      EditorScreen(
        onBack = { navController.popBackStack() },
        onOpenNote = { navController.navigate(Routes.editor(it)) },
      )
    }
  }

  if (palette) CommandPalette(onRun = run, onDismiss = { palette = false })

  sharing?.let { share ->
    ShareDialog(
      share = share,
      onOpenNote = { id ->
        sharing = null
        navController.navigate(Routes.editor(id))
      },
      onDismiss = { sharing = null },
    )
  }
}
