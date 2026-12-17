package com.tracepad.reminders

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tracepad.MainActivity
import com.tracepad.R
import com.tracepad.data.local.ReminderWatch

/** On the activity intent from a tapped reminder: the note to open. */
const val EXTRA_OPEN_NOTE_ID = "com.tracepad.extra.OPEN_NOTE_ID"

internal const val REMINDER_CHANNEL_ID = "reminders"

/** Each note has one notification, tagged with its id. */
internal const val REMINDER_NOTIFICATION_ID = 1

/** The reminder notification's accent: Tracepad amber. */
internal const val REMINDER_ACCENT = 0xFFF5A524.toInt()

/** The notification's title: the note's title, or "Untitled", as on the web. */
internal fun reminderTitle(title: String?): String = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Untitled"

/**
 * Reminder notifications. Tapping one opens its note. A late one says when it was due.
 * Nothing shows while notifications are blocked.
 */
class SystemNotifier(context: Context) : ReminderNotifier {
    private val app = context.applicationContext

    override fun showOnTime(watch: ReminderWatch) = post(watch, "Reminder")

    override fun showLate(watch: ReminderWatch) {
        val due = DateUtils.formatDateTime(
            app, watch.fireAt.toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )
        post(watch, "Late reminder, due $due")
    }

    // The check is areNotificationsEnabled, which covers POST_NOTIFICATIONS on Android 13 and later.
    @SuppressLint("MissingPermission")
    private fun post(watch: ReminderWatch, text: String) {
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(REMINDER_CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            app, 0,
            Intent(app, MainActivity::class.java)
                .setData(Uri.Builder().scheme("tracepad").authority("note").appendPath(watch.noteId).build())
                .putExtra(EXTRA_OPEN_NOTE_ID, watch.noteId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(app, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_reminder)
            // Tracepad amber, for the small bell.
            .setColor(REMINDER_ACCENT)
            .setContentTitle(reminderTitle(watch.title))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(watch.fireAt.toEpochMilli())
            .setShowWhen(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(watch.noteId, REMINDER_NOTIFICATION_ID, notification)
    }
}
