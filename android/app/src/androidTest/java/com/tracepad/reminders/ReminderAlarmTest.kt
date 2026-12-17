package com.tracepad.reminders

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tracepad.TracepadApplication
import com.tracepad.domain.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID

/**
 * On an emulator: a reminder a few seconds ahead fires with no Tracepad screen open. Only the real AlarmManager
 * alarm and AlarmReceiver can show the notification. Uses the app's own database and removes its note afterwards.
 */
@RunWith(AndroidJUnit4::class)
class ReminderAlarmTest {
    private val app = ApplicationProvider.getApplicationContext<TracepadApplication>()
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val noteId = UUID.randomUUID().toString()

    @Before
    fun allow() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            automation.grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        automation.executeShellCommand("appops set ${app.packageName} SCHEDULE_EXACT_ALARM allow").close()
    }

    @After
    fun cleanUp() = runBlocking {
        notifications.cancel(noteId, REMINDER_NOTIFICATION_ID)
        val repository = app.container.repository
        val device = repository.deviceId()
        repository.moveToTrash(noteId, device)
        repository.deleteNoteForever(noteId)
        Unit
    }

    @Test
    fun aReminderAFewSecondsAheadFiresWithTheAppClosed() {
        val container = app.container
        val reminders = checkNotNull(container.reminders)
        val repository = container.repository
        val fireAt = Instant.now().plusSeconds(5)

        runBlocking {
            val device = repository.deviceId()
            repository.commit(noteId, device, null, TextContent(null, null), TextContent("Alarm test", null))
            repository.setReminder(noteId, fireAt, device)
            reminders.sync()
        }
        assertTrue("exact alarms are allowed", canScheduleExactAlarms(app))

        val shown = waitForNotification(timeoutMs = 60_000)

        val extras = shown.notification.extras
        assertEquals("Alarm test", extras.getCharSequence("android.title")?.toString())
        assertEquals("Reminder", extras.getCharSequence("android.text")?.toString())
        assertTrue("not before its time", System.currentTimeMillis() >= fireAt.toEpochMilli())
        val fired = runBlocking { repository.getReminder(noteId)?.lastFiredAt }
        assertNotNull("recorded as fired", fired)
    }

    private fun waitForNotification(timeoutMs: Long): android.service.notification.StatusBarNotification {
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            notifications.activeNotifications.firstOrNull { it.tag == noteId }?.let { return it }
            Thread.sleep(250)
        }
        error("the reminder did not fire within ${timeoutMs / 1000} seconds")
    }
}
