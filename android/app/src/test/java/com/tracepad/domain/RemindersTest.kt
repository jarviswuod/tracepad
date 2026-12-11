package com.tracepad.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RemindersTest {
    private val now = Instant.parse("2025-03-01T08:00:00Z")

    @Test
    fun nowAndEarlierAreRefused() {
        assertEquals(PAST_TIME_MESSAGE, refusalForFireAt(now, now))
        assertEquals(PAST_TIME_MESSAGE, refusalForFireAt(now.minusSeconds(60), now))
        assertNull(refusalForFireAt(now.plusMillis(1), now))
        assertEquals("Pick a future time.", PAST_TIME_MESSAGE)
    }

    @Test
    fun trashedAndMissingNotesPauseArchivedDoNot() {
        assertTrue(reminderIsPaused(noteExists = true, trashedAt = now))
        assertTrue(reminderIsPaused(noteExists = false, trashedAt = null))
        // Archive is not a field here: an archived note is just a note that exists and is not trashed.
        assertFalse(reminderIsPaused(noteExists = true, trashedAt = null))
    }

    @Test
    fun aFireTimeHasFiredOnlyOnceDeliveredAtOrAfterIt() {
        assertFalse(reminderHasFired(now, null))
        assertTrue(reminderHasFired(now, now))
        assertTrue(reminderHasFired(now, now.plusSeconds(5)))
        // Delivered for an earlier time, then moved later: the new time has not fired.
        assertFalse(reminderHasFired(now, now.minusSeconds(3600)))
    }

    @Test
    fun actionsArmFutureShowDueAndSkipPausedOrDelivered() {
        val later = now.plusSeconds(60)
        val earlier = now.minusSeconds(60)
        assertEquals(ReminderAction.ARM, reminderAction(later, null, paused = false, now = now))
        assertEquals(ReminderAction.DUE, reminderAction(earlier, null, paused = false, now = now))
        assertEquals(ReminderAction.DUE, reminderAction(now, null, paused = false, now = now))
        assertEquals(ReminderAction.QUIET, reminderAction(later, null, paused = true, now = now))
        assertEquals(ReminderAction.QUIET, reminderAction(earlier, null, paused = true, now = now))
        assertEquals(ReminderAction.QUIET, reminderAction(earlier, earlier, paused = false, now = now))
    }

    @Test
    fun theDefaultIsThreeHoursAheadWithNoSeconds() {
        val zone = ZoneId.of("Africa/Nairobi")
        val at = Instant.parse("2025-03-01T08:14:37.250Z")
        assertEquals(Instant.parse("2025-03-01T11:14:00Z"), defaultReminderTime(at, zone))
    }

    @Test
    fun theDefaultCrossesMidnightIntoTheNextDay() {
        val zone = ZoneId.of("Africa/Nairobi") // UTC+3
        // 22:30:45 in Nairobi.
        val at = Instant.parse("2025-03-01T19:30:45Z")
        val fireAt = defaultReminderTime(at, zone).atZone(zone)
        assertEquals(2, fireAt.dayOfMonth)
        assertEquals(1, fireAt.hour)
        assertEquals(30, fireAt.minute)
        assertEquals(0, fireAt.second)
        assertEquals(0, fireAt.nano)
    }

    @Test
    fun anExistingReminderOpensOnItsSavedMinute() {
        val zone = ZoneId.of("UTC")
        val saved = Instant.parse("2025-03-05T09:45:00Z")
        assertEquals(saved, reminderFieldTime(saved, now, zone))
        assertEquals(saved, reminderFieldTime(saved.plusSeconds(20), now, zone))
        assertEquals(defaultReminderTime(now, zone), reminderFieldTime(null, now, zone))
    }
}
