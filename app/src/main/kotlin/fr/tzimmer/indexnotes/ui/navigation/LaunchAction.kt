package fr.tzimmer.indexnotes.ui.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.tzimmer.indexnotes.MainActivity
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.data.sync.DriveSyncManager
import fr.tzimmer.indexnotes.domain.driveFileId
import javax.inject.Inject

/** Ce que demande un raccourci ou le widget en ouvrant l'app. */
sealed interface LaunchAction {
  /** « Nouvelle note » : une note vide, ouverte dans l'éditeur. */
  data object NewNote : LaunchAction

  /** Une note épinglée du widget, ouverte dans l'éditeur. */
  data class OpenNote(
    val noteId: String,
  ) : LaunchAction

  /** Back from the Google picker: open the shared folder of this file. */
  data class JoinShare(
    val fileId: String,
  ) : LaunchAction

  companion object {
    const val ACTION_NEW_NOTE = "fr.tzimmer.indexnotes.NEW_NOTE"
    const val ACTION_OPEN_NOTE = "fr.tzimmer.indexnotes.OPEN_NOTE"
    const val EXTRA_NOTE_ID = "noteId"

    /** La demande portée par l'intention qui ouvre l'app (aucune pour une ouverture normale). */
    fun from(intent: Intent?): LaunchAction? =
      when (intent?.action) {
        ACTION_NEW_NOTE -> {
          NewNote
        }

        Intent.ACTION_VIEW -> {
          intent.data
            ?.takeIf { it.host == "partage" }
            ?.getQueryParameter("file")
            ?.let { driveFileId(it) }
            ?.let { JoinShare(it) }
        }

        ACTION_OPEN_NOTE -> {
          intent.getStringExtra(EXTRA_NOTE_ID)?.let { OpenNote(it) }
        }

        else -> {
          null
        }
      }

    /** L'intention « Nouvelle note », pour le raccourci et le widget. */
    fun newNoteIntent(context: Context): Intent =
      Intent(context, MainActivity::class.java)
        .setAction(ACTION_NEW_NOTE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** L'intention qui ouvre une note ; l'adresse la distingue de celle des autres notes. */
    fun openNoteIntent(
      context: Context,
      noteId: String,
    ): Intent =
      Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_NOTE)
        .setData(Uri.parse("indexnotes://note/$noteId"))
        .putExtra(EXTRA_NOTE_ID, noteId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
  }
}

/** Crée la note demandée par un raccourci ou le widget. */
@HiltViewModel
class LaunchViewModel
  @Inject
  constructor(
    private val repository: NotesRepository,
    private val sync: DriveSyncManager,
  ) : ViewModel() {
    fun joinShare(
      fileId: String,
      onDone: (String?, String?) -> Unit,
    ) = sync.joinShare(fileId, onDone)

    suspend fun createNote(): String = repository.createNote(folderId = null)
  }
