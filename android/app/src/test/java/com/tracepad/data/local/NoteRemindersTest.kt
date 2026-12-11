package com.tracepad.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Setting, moving and removing a reminder, and recording a firing, on an in-memory Room. */
@RunWith(AndroidJUnit4::class)
class NoteRemindersTest {
    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private var now = Instant.parse("2025-03-01T08:00:00Z")
    private var ids = 0
    private val device = "11111111-1111-4111-8111-111111111111"

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db, clock = { now }, newId = { "id-${++ids}" })
    }

    @After
    fun close() = db.close()

    private suspend fun createNote(noteId: String, title: String) {
        repo.commit(noteId, device, null, TextContent(null, null), TextContent(title, null))
        now = now.plusSeconds(1)
    }

    private suspend fun reminderRows() = db.outboxDao().getAllPending().filter { it.entityType == EntityType.REMINDER }

    private suspend fun reminderEvents(noteId: String) =
        db.historyDao().getForNote(noteId).filter { it.type.name.startsWith("REMINDER") }.sortedBy { it.occurredAt }

    @Test
    fun settingAReminderWritesTheRowOneHistoryEntryAndOneOutboxRowWithNoVersion() = runTest {
        createNote("n1", "Dentist")
        val versions = db.noteDao().getVersions("n1").size
        val fireAt = now.plusSeconds(3600)

        assertEquals(SetReminderResult.Saved(changed = true), repo.setReminder("n1", fireAt, device))

        val stored = db.reminderDao().get("n1")!!
        assertEquals(fireAt, stored.fireAt)
        assertNull("repeating reminders are version 2", stored.repeatInterval)
        assertNull(stored.lastFiredAt)
        assertEquals(now, stored.updatedAt)
        assertEquals(versions, db.noteDao().getVersions("n1").size)
        val event = reminderEvents("n1").single()
        assertEquals(HistoryEventType.REMINDER_SET, event.type)
        assertEquals(device, event.deviceId)
        assertEquals(JsonPrimitive(fireAt.toString()), event.payload?.get("fire_at"))
        val row = reminderRows().single()
        assertEquals(ChangeOp.CREATE, row.op)
        assertEquals("n1", row.entityId)
        assertEquals(
            setOf("note_id", "fire_at", "repeat_interval", "last_fired_at", "dismissed_at", "updated_at"),
            row.payload.keys,
        )
        assertEquals(JsonPrimitive(fireAt.toString()), row.payload["fire_at"])
        assertEquals(JsonNull, row.payload["repeat_interval"])
    }

    @Test
    fun aPastTimeIsRefusedAndNothingIsWritten() = runTest {
        createNote("n1", "Dentist")
        val before = db.outboxDao().countPending()

        assertEquals(SetReminderResult.PastTime, repo.setReminder("n1", now, device))
        assertEquals(SetReminderResult.PastTime, repo.setReminder("n1", now.minusSeconds(60), device))

        assertNull(db.reminderDao().get("n1"))
        assertTrue(reminderEvents("n1").isEmpty())
        assertEquals(before, db.outboxDao().countPending())
    }

    @Test
    fun aNoteWithNoRowYetGetsNoReminder() = runTest {
        assertEquals(SetReminderResult.NoNote, repo.setReminder("new", now.plusSeconds(60), device))
        assertNull(db.reminderDao().get("new"))
    }

    @Test
    fun changingTheTimeIsAnUpdateAndTheSameTimeChangesNothing() = runTest {
        createNote("n1", "Dentist")
        val first = now.plusSeconds(3600)
        repo.setReminder("n1", first, device)
        now = now.plusSeconds(1)

        assertEquals(SetReminderResult.Saved(changed = false), repo.setReminder("n1", first, device))
        assertEquals(1, reminderRows().size)

        val second = first.plusSeconds(1800)
        assertEquals(SetReminderResult.Saved(changed = true), repo.setReminder("n1", second, device))
        assertEquals(second, db.reminderDao().get("n1")!!.fireAt)
        assertEquals(
            listOf(HistoryEventType.REMINDER_SET, HistoryEventType.REMINDER_CHANGED),
            reminderEvents("n1").map { it.type },
        )
        assertEquals(listOf(ChangeOp.CREATE, ChangeOp.UPDATE), reminderRows().map { it.op })
    }

    @Test
    fun removingWritesAHistoryEntryAndADeleteRow() = runTest {
        createNote("n1", "Dentist")
        val fireAt = now.plusSeconds(3600)
        repo.setReminder("n1", fireAt, device)
        now = now.plusSeconds(1)

        assertTrue(repo.removeReminder("n1", device))
        assertFalse("nothing left to remove", repo.removeReminder("n1", device))

        assertNull(db.reminderDao().get("n1"))
        val removed = reminderEvents("n1").last()
        assertEquals(HistoryEventType.REMINDER_REMOVED, removed.type)
        assertEquals(JsonPrimitive(fireAt.toString()), removed.payload?.get("fire_at"))
        val row = reminderRows().last()
        assertEquals(ChangeOp.DELETE, row.op)
        assertEquals("n1", row.entityId)
    }

    @Test
    fun aFiringIsRecordedOnceWithAnOutboxRowAndNoHistory() = runTest {
        createNote("n1", "Dentist")
        val fireAt = now.plusSeconds(60)
        repo.setReminder("n1", fireAt, device)
        val events = reminderEvents("n1").size
        now = fireAt.plusSeconds(2)

        assertFalse("another fire time", repo.markReminderFired("n1", fireAt.plusSeconds(1)))
        assertTrue(repo.markReminderFired("n1", fireAt))
        assertFalse("only one caller wins", repo.markReminderFired("n1", fireAt))

        val stored = db.reminderDao().get("n1")!!
        assertEquals(now, stored.lastFiredAt)
        assertEquals(events, reminderEvents("n1").size)
        val row = reminderRows().last()
        assertEquals(ChangeOp.UPDATE, row.op)
        assertEquals(JsonPrimitive(now.toString()), row.payload["last_fired_at"])
    }

    @Test
    fun watchesArePausedForTrashedNotesButNotForArchivedOnes() = runTest {
        createNote("trashed", "Trashed")
        createNote("archived", "Archived")
        createNote("plain", "Plain")
        repo.setReminder("plain", now.plusSeconds(300), device)
        repo.setReminder("archived", now.plusSeconds(200), device)
        repo.setReminder("trashed", now.plusSeconds(100), device)
        repo.moveToTrash("trashed", device)
        repo.setArchived("archived", true, device)

        val watches = repo.listReminderWatches()

        assertEquals("soonest first", listOf("trashed", "archived", "plain"), watches.map { it.noteId })
        assertEquals(listOf(true, false, false), watches.map { it.paused })
        assertEquals(listOf("Trashed", "Archived", "Plain"), watches.map { it.title })
    }
}
