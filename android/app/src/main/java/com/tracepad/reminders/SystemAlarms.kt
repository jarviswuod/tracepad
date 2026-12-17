package com.tracepad.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.time.Instant

/** Extras on the alarm's broadcast. */
internal const val EXTRA_NOTE_ID = "com.tracepad.extra.NOTE_ID"
internal const val EXTRA_FIRE_AT = "com.tracepad.extra.FIRE_AT"
internal const val ACTION_REMINDER_ALARM = "com.tracepad.action.REMINDER_ALARM"

/** True when Alarms & reminders is allowed. Before Android 12 every app may set exact alarms. */
fun canScheduleExactAlarms(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

/** The system screen where the user turns on Alarms & reminders for Tracepad. Null before Android 12. */
fun exactAlarmSettingsIntent(context: Context): Intent? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
    } else {
        null
    }

/**
 * AlarmManager, one alarm per note. With Alarms & reminders allowed, `setExactAndAllowWhileIdle` fires on time even
 * in Doze. Without it, `setAndAllowWhileIdle` still fires with the app closed, but may be a few minutes late.
 * Each note's broadcast has its own data URI, so arming a note again replaces its alarm and never another note's.
 */
class SystemAlarms(context: Context) : AlarmScheduler {
    private val app = context.applicationContext
    private val manager = app.getSystemService(AlarmManager::class.java)

    override fun canScheduleExact(): Boolean = canScheduleExactAlarms(app)

    override fun schedule(noteId: String, fireAt: Instant, exact: Boolean) {
        val at = fireAt.toEpochMilli()
        val operation = PendingIntent.getBroadcast(
            app, 0,
            alarmIntent(noteId).putExtra(EXTRA_FIRE_AT, at),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (exact && canScheduleExact()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (_: SecurityException) {
                // The permission was turned off a moment ago. The alarm is set without it.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
    }

    override fun cancel(noteId: String) {
        val operation = PendingIntent.getBroadcast(
            app, 0, alarmIntent(noteId), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        manager.cancel(operation)
        operation.cancel()
    }

    private fun alarmIntent(noteId: String): Intent =
        Intent(app, AlarmReceiver::class.java)
            .setAction(ACTION_REMINDER_ALARM)
            .setData(Uri.Builder().scheme("tracepad").authority("reminder").appendPath(noteId).build())
            .putExtra(EXTRA_NOTE_ID, noteId)
}
