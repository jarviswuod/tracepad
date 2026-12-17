package com.tracepad.reminders

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.AppContainer
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.PulledChange
import com.tracepad.data.local.ReminderWatch
import com.tracepad.data.local.SyncRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** AlarmManager as a map: what is armed, exact or not, and every call made. */
class FakeAlarms : AlarmScheduler {
    @Volatile
    var exactAllowed = true
    val armed: MutableMap<String, Pair<Instant, Boolean>> = java.util.concurrent.ConcurrentHashMap()
    val calls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    override fun canScheduleExact(): Boolean = exactAllowed

    override fun schedule(noteId: String, fireAt: Instant, exact: Boolean) {
        armed[noteId] = fireAt to exact
        calls += "set $noteId"
    }

    override fun cancel(noteId: String) {
        armed.remove(noteId)
        calls += "cancel $noteId"
    }

    /** The alarm goes off. A one-shot alarm is gone once it has fired. */
    fun ring(noteId: String): Instant = armed.remove(noteId)!!.first

    /** A restart: the phone forgets every alarm. */
    fun reboot() {
        armed.clear()
        calls.clear()
    }
}

class FakeNotifier : ReminderNotifier {
    val shown: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    override fun showOnTime(watch: ReminderWatch) {
        shown += "on time ${watch.noteId} ${watch.title}"
    }

    override fun showLate(watch: ReminderWatch) {
        shown += "late ${watch.noteId} ${watch.title}"
    }
}

@RunWith(AndroidJUnit4::class)
class ReminderSchedulerTest {
    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private var now = Instant.parse("2025-03-01T08:00:00Z")
    private var ids = 0
    private val device = "11111111-1111-4111-8111-111111111111"
    private val laptop = "22222222-2222-4222-8222-222222222222"
    private val alarms = FakeAlarms()
    private val notifier = FakeNotifier()
    private lateinit var scheduler: ReminderScheduler

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db, clock = { now }, newId = { "id-${++ids}" })
        scheduler = newProcess()
    }

    @After
    fun close() = db.close()

    /** A fresh app process: same Room and the same phone alarms, but no memory of what it armed. */
    private fun newProcess() = ReminderScheduler(repo, alarms, notifier, clock = { now })

    private suspend fun note(noteId: String, title: String) {
        repo.commit(noteId, device, null, TextContent(null, null), TextContent(title, null))
    }

    private suspend fun noteWithReminder(noteId: String, title: String, inSeconds: Long): Instant {
        note(noteId, title)
        val fireAt = now.plusSeconds(inSeconds)
        repo.setReminder(noteId, fireAt, device)
        return fireAt
    }

    @Test
    fun setArmsOneExactAlarmAtTheStoredTime() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)

        scheduler.sync()

        assertEquals(mapOf("n1" to (fireAt to true)), alarms.armed.toMap())
        assertTrue(notifier.shown.isEmpty())
        // Nothing changed, so nothing is set again.
        scheduler.sync()
        assertEquals(listOf("set n1"), alarms.calls.toList())
    }

    @Test
    fun withoutExactAlarmsTheAlarmIsInexactAndTurnsExactOnceAllowed() = runTest {
        alarms.exactAllowed = false
        val fireAt = noteWithReminder("n1", "Dentist", 600)

        scheduler.sync()
        assertEquals(fireAt to false, alarms.armed["n1"])

        alarms.exactAllowed = true
        scheduler.rearmAll()
        assertEquals(fireAt to true, alarms.armed["n1"])
    }

    @Test
    fun changingTheTimeDropsTheOldAlarmAndArmsTheNewOne() = runTest {
        noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()
        val moved = now.plusSeconds(1200)
        repo.setReminder("n1", moved, device)

        scheduler.sync()

        assertEquals(mapOf("n1" to (moved to true)), alarms.armed.toMap())
        // The old alarm is gone: an old broadcast that still arrives is ignored.
        now = now.plusSeconds(601)
        scheduler.fire("n1", now.minusSeconds(1))
        assertTrue(notifier.shown.isEmpty())
    }

    @Test
    fun removingCancelsTheAlarm() = runTest {
        noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()

        repo.removeReminder("n1", device)
        scheduler.sync()

        assertTrue(alarms.armed.isEmpty())
        assertEquals("cancel n1", alarms.calls.last())
    }

    @Test
    fun trashPausesTheAlarmAndRestoreBringsItBack() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()

        repo.moveToTrash("n1", device)
        scheduler.sync()
        assertTrue("paused in the trash", alarms.armed.isEmpty())
        scheduler.fire("n1", fireAt)
        assertTrue(notifier.shown.isEmpty())

        repo.restoreFromTrash("n1", device)
        scheduler.sync()
        assertEquals(fireAt to true, alarms.armed["n1"])
    }

    @Test
    fun aReminderWhoseTimePassedInTheTrashShowsAsLateOnceRestored() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 60)
        scheduler.sync()
        repo.moveToTrash("n1", device)
        scheduler.sync()

        now = fireAt.plusSeconds(300)
        scheduler.sync()
        assertTrue("nothing fires while trashed", notifier.shown.isEmpty())

        repo.restoreFromTrash("n1", device)
        scheduler.sync()
        assertEquals(listOf("late n1 Dentist"), notifier.shown.toList())
        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun anArchivedNoteStillFires() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)
        repo.setArchived("n1", true, device)
        scheduler.sync()
        assertEquals(fireAt to true, alarms.armed["n1"])

        now = fireAt
        scheduler.fire("n1", fireAt)

        assertEquals(listOf("on time n1 Dentist"), notifier.shown.toList())
    }

    @Test
    fun anAlarmShowsOnceAndIsRecordedAsFired() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()

        now = fireAt.plusSeconds(1)
        scheduler.fire("n1", alarms.ring("n1"))
        // A repeated broadcast is not shown again.
        scheduler.fire("n1", fireAt)
        scheduler.sync()

        assertEquals(listOf("on time n1 Dentist"), notifier.shown.toList())
        assertEquals(now, db.reminderDao().get("n1")!!.lastFiredAt)
        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun aReminderDueWithItsAlarmOnTheWayIsLeftToTheAlarm() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()

        // A note write lands the moment the reminder is due, a beat before the broadcast.
        now = fireAt
        scheduler.sync()
        assertTrue(notifier.shown.isEmpty())

        scheduler.fire("n1", fireAt)
        assertEquals(listOf("on time n1 Dentist"), notifier.shown.toList())
    }

    @Test
    fun anEarlyAlarmWaitsForItsTimeAgain() = runTest {
        val fireAt = noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()
        alarms.armed.clear()

        scheduler.fire("n1", fireAt)

        assertTrue(notifier.shown.isEmpty())
        assertEquals(fireAt to true, alarms.armed["n1"])
    }

    @Test
    fun afterARebootEveryAlarmIsSetAgainFromRoomAndMissedOnesShowAsLate() = runTest {
        val missed = noteWithReminder("missed", "Call mum", 60)
        val upcoming = noteWithReminder("upcoming", "Dentist", 3600)
        val archived = noteWithReminder("archived", "Pay rent", 7200)
        repo.setArchived("archived", true, device)
        noteWithReminder("trashed", "Old", 60)
        repo.moveToTrash("trashed", device)
        scheduler.sync()

        // Switched off before the first reminder and back on after it.
        alarms.reboot()
        now = missed.plusSeconds(600)
        val booted = newProcess()
        booted.rearmAll()

        assertEquals(mapOf("upcoming" to (upcoming to true), "archived" to (archived to true)), alarms.armed.toMap())
        assertEquals(listOf("late missed Call mum"), notifier.shown.toList())
        assertEquals(now, db.reminderDao().get("missed")!!.lastFiredAt)

        // A second boot does not show it again.
        alarms.reboot()
        newProcess().rearmAll()
        assertEquals(1, notifier.shown.size)
    }

    @Test
    fun theFirstSyncOfAProcessCancelsAnAlarmLeftForATrashedNote() = runTest {
        noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()
        repo.moveToTrash("n1", device)

        // The process died before its sync after the trash.
        newProcess().sync()

        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun aReminderSyncedFromAnotherDeviceDropsTheOldAlarmAndArmsTheNewOne() = runTest {
        noteWithReminder("n1", "Dentist", 600)
        scheduler.sync()
        val store = SyncRepository(db, repo::deviceId)
        val moved = now.plusSeconds(5400)

        store.applyPulled(listOf(pulledReminder(1, "n1", moved, updatedAt = now.plusSeconds(5))), 0, 1, null, null)
        scheduler.sync()
        assertEquals(mapOf("n1" to (moved to true)), alarms.armed.toMap())

        store.applyPulled(listOf(pulledReminderDelete(2, "n1")), 1, 2, null, null)
        scheduler.sync()
        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun aReminderSetOnTheLaptopFiresOnThePhoneAtTheStoredTime() = runTest {
        note("n1", "Dentist")
        val store = SyncRepository(db, repo::deviceId)
        val fireAt = now.plusSeconds(120)

        store.applyPulled(listOf(pulledReminder(1, "n1", fireAt, updatedAt = now)), 0, 1, null, null)
        scheduler.sync()
        assertEquals(fireAt to true, alarms.armed["n1"])

        now = fireAt
        scheduler.fire("n1", fireAt)
        assertEquals(listOf("on time n1 Dentist"), notifier.shown.toList())
    }

    @Test
    fun logOutCancelsEveryAlarm() = runTest {
        noteWithReminder("n1", "Dentist", 600)
        noteWithReminder("n2", "Gym", 900)
        scheduler.sync()

        SyncRepository(db, repo::deviceId).clearLocalData()
        scheduler.sync()

        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun theAppArmsAlarmsByItselfWhenRemindersChange() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            AppContainer(repo, scope, reminders = scheduler)
            val fireAt = runBlocking { noteWithReminder("n1", "Dentist", 600) }
            waitFor { alarms.armed["n1"] == (fireAt to true) }

            runBlocking { repo.moveToTrash("n1", device) }
            waitFor { alarms.armed.isEmpty() }
            assertNull(alarms.armed["n1"])
        } finally {
            scope.cancel()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "timed out" }
            Thread.sleep(20)
        }
    }

    private fun pulledReminder(seq: Long, noteId: String, fireAt: Instant, updatedAt: Instant) = PulledChange(
        seq = seq,
        entityType = EntityType.REMINDER,
        entityId = noteId,
        op = ChangeOp.UPDATE,
        payload = JsonObject(
            mapOf(
                "note_id" to JsonPrimitive(noteId),
                "fire_at" to JsonPrimitive(fireAt.toString()),
                "repeat_interval" to JsonNull,
                "last_fired_at" to JsonNull,
                "dismissed_at" to JsonNull,
                "updated_at" to JsonPrimitive(updatedAt.toString()),
            ),
        ),
        receivedAt = updatedAt,
        deviceId = laptop,
        deviceName = "Laptop",
    )

    private fun pulledReminderDelete(seq: Long, noteId: String) = PulledChange(
        seq = seq,
        entityType = EntityType.REMINDER,
        entityId = noteId,
        op = ChangeOp.DELETE,
        payload = JsonObject(emptyMap()),
        receivedAt = now,
        deviceId = laptop,
        deviceName = "Laptop",
    )
}
