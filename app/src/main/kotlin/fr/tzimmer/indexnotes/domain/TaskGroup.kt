package fr.tzimmer.indexnotes.domain

/** A note and its boxes still to tick. */
data class TaskGroup(
  val note: Note,
  val tasks: List<ChecklistItem>,
)

/**
 * "Tâches et actions": every box not ticked yet, note by note, the most recently modified
 * first. Locked notes are left out: their text stays hidden.
 */
fun openTasks(notes: List<Note>): List<TaskGroup> =
  notes
    .filter { it.locked.not() && it.deletedAt == null }
    .map { note -> TaskGroup(note, checklistItems(note.body).filter { it.checked.not() }) }
    .filter { it.tasks.isNotEmpty() }
    .sortedByDescending { it.note.updatedAt }
