package com.tracepad.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.MainActivity
import com.tracepad.R
import com.tracepad.data.local.ReminderWatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant

/** The real AlarmManager and NotificationManager calls, on Robolectric's shadows. */
@RunWith(AndroidJUnit4::class)
class SystemRemindersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val shadowAlarms get() = shadowOf(alarmManager)
    private val fireAt = Instant.parse("2030-03-01T09:30:00Z")

    @Before
    fun allowExact() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @After
    fun reset() = ShadowAlarmManager.reset()

    @Test
    fun anExactAlarmUsesSetExactAndAllowWhileIdleForTheNote() {
        val alarms = SystemAlarms(context)
        assertTrue(alarms.canScheduleExact())

        alarms.schedule("n1", fireAt, exact = true)

        val alarm = shadowAlarms.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(fireAt.toEpochMilli(), alarm.triggerAtMs)
        assertEquals("exact", ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertTrue("fires in Doze", alarm.isAllowWhileIdle)
        val broadcast = shadowOf(alarm.operation).savedIntent
        assertEquals(ACTION_REMINDER_ALARM, broadcast.action)
        assertEquals(AlarmReceiver::class.java.name, broadcast.component?.className)
        assertEquals("n1", broadcast.getStringExtra(EXTRA_NOTE_ID))
        assertEquals(fireAt.toEpochMilli(), broadcast.getLongExtra(EXTRA_FIRE_AT, -1))
    }

    @Test
    fun withoutThePermissionTheAlarmIsInexactButStillWakesThePhone() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val alarms = SystemAlarms(context)
        assertFalse(alarms.canScheduleExact())

        // Even when asked for exact, an alarm without the permission falls back.
        alarms.schedule("n1", fireAt, exact = true)

        val alarm = shadowAlarms.scheduledAlarms.single()
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(fireAt.toEpochMilli(), alarm.triggerAtMs)
    }

    @Test
    fun armingANoteAgainReplacesItsAlarmAndCancelOnlyTouchesThatNote() {
        val alarms = SystemAlarms(context)
        alarms.schedule("n1", fireAt, exact = true)
        alarms.schedule("n2", fireAt.plusSeconds(60), exact = true)
        val moved = fireAt.plusSeconds(3600)

        alarms.schedule("n1", moved, exact = true)
        assertEquals(2, shadowAlarms.scheduledAlarms.size)
        val n1 = shadowAlarms.scheduledAlarms.single { shadowOf(it.operation).savedIntent.getStringExtra(EXTRA_NOTE_ID) == "n1" }
        assertEquals(moved.toEpochMilli(), n1.triggerAtMs)

        alarms.cancel("n1")
        alarms.cancel("never-armed")
        val left = shadowAlarms.scheduledAlarms.single()
        assertEquals("n2", shadowOf(left.operation).savedIntent.getStringExtra(EXTRA_NOTE_ID))
    }

    @Test
    fun theExactAlarmSettingOpensForTracepad() {
        val intent = exactAlarmSettingsIntent(context)
        assertNotNull(intent)
        assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, intent!!.action)
        assertEquals("package:${context.packageName}", intent.dataString)
    }

    @Test
    fun aNotificationShowsTheNoteAndTappingItOpensTheNote() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val notifier = SystemNotifier(context)

        notifier.showOnTime(ReminderWatch("n1", fireAt, null, paused = false, title = "Dentist"))
        notifier.showLate(ReminderWatch("n2", fireAt, null, paused = false, title = null))

        val onTime = shadowOf(manager).getNotification("n1", REMINDER_NOTIFICATION_ID)
        assertEquals("Dentist", shadowOf(onTime).contentTitle)
        assertEquals("Reminder", shadowOf(onTime).contentText)
        assertEquals(REMINDER_CHANNEL_ID, onTime.channelId)
        // The bell stays the small icon and shows in Tracepad amber.
        assertEquals(R.drawable.ic_notification_reminder, onTime.smallIcon.resId)
        assertEquals(0xFFF5A524.toInt(), onTime.color)
        val open = shadowOf(onTime.contentIntent)
        assertTrue(open.isActivity)
        assertEquals(MainActivity::class.java.name, open.savedIntent.component?.className)
        assertEquals("n1", open.savedIntent.getStringExtra(EXTRA_OPEN_NOTE_ID))

        val late = shadowOf(manager).getNotification("n2", REMINDER_NOTIFICATION_ID)
        assertEquals("Untitled", shadowOf(late).contentTitle)
        assertEquals(0xFFF5A524.toInt(), late.color)
        assertTrue(shadowOf(late).contentText.toString().startsWith("Late reminder, due "))
        assertEquals("n2", shadowOf(late.contentIntent).savedIntent.getStringExtra(EXTRA_OPEN_NOTE_ID))
    }

    @Test
    fun theManifestAsksForTheReminderPermissionsAndRegistersBothReceivers() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions.orEmpty().toSet()
        assertTrue(Manifest.permission.SCHEDULE_EXACT_ALARM in asked)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in asked)
        assertTrue(Manifest.permission.RECEIVE_BOOT_COMPLETED in asked)

        fun receiversFor(action: String) = context.packageManager
            .queryBroadcastReceivers(Intent(action).setPackage(context.packageName), 0)
            .map { it.activityInfo.name }
        assertEquals(listOf(BootReceiver::class.java.name), receiversFor(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(
            listOf(BootReceiver::class.java.name),
            receiversFor(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
        )
    }
}
