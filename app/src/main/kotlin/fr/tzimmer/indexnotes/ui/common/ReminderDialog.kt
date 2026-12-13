package fr.tzimmer.indexnotes.ui.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.QuickReminder
import fr.tzimmer.indexnotes.domain.quickReminderAt
import fr.tzimmer.indexnotes.domain.reminderAt

/** "jeudi 14 décembre, 09:00": a reminder, with the weekday, as shown and read. */
fun reminderText(
  context: Context,
  at: Long,
): String =
  DateUtils.formatDateTime(
    context,
    at,
    DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
  )

private enum class Step {
  CHOICES,
  DATE,
  TIME,
  PERMISSION,
}

private const val DAY_MS = 24L * 60 * 60 * 1000
private const val MORNING_HOUR = 9

/**
 * "Définir un rappel": quick choices ("Dans 1 heure", "Demain matin à 9 h"), or a date then a
 * time typed in Material's pickers; "Supprimer le rappel" when there is one. On Android 13 and
 * later, the notification permission is asked before [onSet] receives the moment (null: removed)
 * and whether notifications can be shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderDialog(
  current: Long?,
  onSet: (at: Long?, notificationsAllowed: Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var step by remember { mutableStateOf(Step.CHOICES) }
  var pickedDay by remember { mutableStateOf<Long?>(null) }
  var pending by remember { mutableStateOf<Long?>(null) }
  var tooEarly by remember { mutableStateOf(false) }

  val permission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      pending?.let { onSet(it, granted) }
    }

  fun choose(at: Long) {
    val needsPermission =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    if (needsPermission) {
      pending = at
      step = Step.PERMISSION
      permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      onSet(at, true)
    }
  }

  when (step) {
    Step.CHOICES -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (current == null) R.string.reminder_set else R.string.reminder_change)) },
        text = {
          Column {
            if (current != null) {
              Text(
                stringResource(R.string.reminder_current, reminderText(context, current)),
                modifier = Modifier.padding(bottom = 8.dp),
              )
            }
            ChoiceButton(stringResource(R.string.reminder_in_one_hour)) {
              choose(quickReminderAt(QuickReminder.IN_ONE_HOUR, System.currentTimeMillis()))
            }
            ChoiceButton(stringResource(R.string.reminder_tomorrow_morning)) {
              choose(quickReminderAt(QuickReminder.TOMORROW_MORNING, System.currentTimeMillis()))
            }
            ChoiceButton(stringResource(R.string.reminder_pick)) { step = Step.DATE }
            if (current != null) {
              ChoiceButton(stringResource(R.string.reminder_remove)) { onSet(null, true) }
            }
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
      )
    }

    Step.DATE -> {
      val today = System.currentTimeMillis() / DAY_MS * DAY_MS
      val state =
        rememberDatePickerState(
          initialSelectedDateMillis = pickedDay ?: today,
          selectableDates =
            object : SelectableDates {
              override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today
            },
        )
      DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
          TextButton(
            enabled = state.selectedDateMillis != null,
            onClick = {
              pickedDay = state.selectedDateMillis
              step = Step.TIME
            },
          ) { Text(stringResource(R.string.action_next)) }
        },
        dismissButton = { TextButton(onClick = { step = Step.CHOICES }) { Text(stringResource(R.string.back)) } },
      ) {
        DatePicker(
          state = state,
          title = {
            Text(
              stringResource(R.string.reminder_pick_date),
              modifier = Modifier.padding(start = 24.dp, top = 16.dp).semantics { heading() },
            )
          },
        )
      }
    }

    Step.TIME -> {
      val time = rememberTimePickerState(initialHour = MORNING_HOUR, initialMinute = 0, is24Hour = true)
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_pick_time)) },
        text = {
          Column {
            TimeInput(state = time)
            if (tooEarly) {
              Text(
                stringResource(R.string.reminder_in_past),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
              )
            }
          }
        },
        confirmButton = {
          TextButton(
            onClick = {
              val at = reminderAt(requireNotNull(pickedDay), time.hour, time.minute)
              if (at <= System.currentTimeMillis()) tooEarly = true else choose(at)
            },
          ) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = { TextButton(onClick = { step = Step.DATE }) { Text(stringResource(R.string.back)) } },
      )
    }

    // Android's permission window is shown: nothing of ours on top of it
    Step.PERMISSION -> {}
  }
}

@Composable
private fun ChoiceButton(
  label: String,
  onClick: () -> Unit,
) {
  TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Text(label, modifier = Modifier.fillMaxWidth())
  }
}

/** What is said once a reminder is set or removed. */
fun reminderAnnouncement(
  context: Context,
  at: Long?,
  notificationsAllowed: Boolean,
): String =
  when {
    at == null -> context.getString(R.string.reminder_removed)
    notificationsAllowed -> context.getString(R.string.reminder_done, reminderText(context, at))
    else -> context.getString(R.string.reminder_done_silent, reminderText(context, at))
  }
