package com.tracepad.ui.editor

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.ReminderEntity
import com.tracepad.domain.reminderFieldTime
import com.tracepad.ui.TracepadIcons
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val EDITOR_REMINDER_SHEET_TAG = "editor-reminder-sheet"
const val REMINDER_DATE_TAG = "reminder-date"
const val REMINDER_TIME_TAG = "reminder-time"
const val REMINDER_SAVE_TAG = "reminder-save"
const val REMINDER_REMOVE_TAG = "reminder-remove"
const val REMINDER_ERROR_TAG = "reminder-error"
const val EXACT_ALARM_DIALOG_TAG = "exact-alarm-dialog"

/**
 * Remind me: a date and a time, then Save. A new reminder opens three hours ahead with no seconds; an existing one
 * opens on its saved time. A past time stays open with "Pick a future time." A note with a reminder can remove it.
 * [onSave] returns the refusal, or null once the reminder is saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderSheet(
    color: Color,
    reminder: ReminderEntity?,
    onSave: (Instant) -> String?,
    onSaved: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    var picked by remember {
        mutableStateOf(LocalDateTime.ofInstant(reminderFieldTime(reminder?.fireAt, Instant.now(), zone), zone))
    }
    var error by remember { mutableStateOf<String?>(null) }
    var dateDialog by remember { mutableStateOf(false) }
    var timeDialog by remember { mutableStateOf(false) }

    EditorSheet(color, EDITOR_REMINDER_SHEET_TAG, onDismiss = onDismiss) { close ->
        Text(
            if (reminder == null) "Remind me" else "Change reminder",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(Modifier.testTag(REMINDER_DATE_TAG)) {
            SheetRow(TracepadIcons.Remind, picked.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))) {
                dateDialog = true
            }
        }
        Row(Modifier.testTag(REMINDER_TIME_TAG)) {
            SheetRow(TracepadIcons.History, picked.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))) {
                timeDialog = true
            }
        }
        error?.let {
            Text(
                it,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(REMINDER_ERROR_TAG),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            if (reminder != null) {
                TextButton(onClick = { close(onRemove) }, modifier = Modifier.testTag(REMINDER_REMOVE_TAG)) {
                    Text("Remove reminder")
                }
            }
            TextButton(
                onClick = {
                    error = onSave(picked.atZone(zone).toInstant())
                    if (error == null) close(onSaved)
                },
                modifier = Modifier.testTag(REMINDER_SAVE_TAG),
            ) {
                Text("Save")
            }
        }
    }

    if (dateDialog) {
        // The date picker counts whole days in UTC.
        val state = rememberDatePickerState(
            initialSelectedDateMillis = picked.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { dateDialog = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        picked = LocalDateTime.of(day, picked.toLocalTime())
                        error = null
                    }
                    dateDialog = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { dateDialog = false }) { Text("Cancel") } },
        ) {
            DatePicker(state)
        }
    }

    if (timeDialog) {
        val state = rememberTimePickerState(picked.hour, picked.minute, is24Hour)
        AlertDialog(
            onDismissRequest = { timeDialog = false },
            confirmButton = {
                TextButton(onClick = {
                    picked = LocalDateTime.of(picked.toLocalDate(), LocalTime.of(state.hour, state.minute))
                    error = null
                    timeDialog = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { timeDialog = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
}

/**
 * Without Alarms & reminders, a reminder may arrive a few minutes late. Allow opens the system setting;
 * Tracepad sets its alarms again as soon as it is turned on.
 */
@Composable
internal fun ExactAlarmDialog(onAllow: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(EXACT_ALARM_DIALOG_TAG),
        title = { Text("Allow exact alarms") },
        text = {
            Text(
                "Turn on Alarms & reminders for Tracepad so reminders arrive on time. " +
                    "Without it, a reminder may arrive a few minutes late.",
            )
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}
