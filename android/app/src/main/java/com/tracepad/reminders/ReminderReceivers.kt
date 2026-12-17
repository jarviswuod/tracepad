package com.tracepad.reminders

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tracepad.TracepadApplication
import kotlinx.coroutines.launch
import java.time.Instant

/** Runs [work] on the app's scope while the system keeps the process alive for this broadcast. */
private fun BroadcastReceiver.runAsync(context: Context, work: suspend (ReminderScheduler) -> Unit) {
    val container = (context.applicationContext as? TracepadApplication)?.container ?: return
    val scheduler = container.reminders ?: return
    val pending = goAsync()
    container.appScope.launch {
        try {
            work(scheduler)
        } finally {
            pending.finish()
        }
    }
}

/** A reminder's alarm went off: show its notification, unless Room says it moved, was removed or was trashed. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMINDER_ALARM) return
        val noteId = intent.getStringExtra(EXTRA_NOTE_ID) ?: return
        val fireAt = intent.getLongExtra(EXTRA_FIRE_AT, -1L).takeIf { it >= 0 }?.let(Instant::ofEpochMilli) ?: return
        runAsync(context) { it.fire(noteId, fireAt) }
    }
}

/**
 * The phone restarted, or Alarms & reminders was just allowed: every alarm is set again from Room, exact where
 * allowed. Reminders whose time passed while the phone was off are shown as late.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in REARM_ACTIONS) return
        runAsync(context) { it.rearmAll() }
    }

    private companion object {
        val REARM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
