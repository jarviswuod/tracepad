package com.tracepad.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class TracepadDatabaseTest {
    private lateinit var db: TracepadDatabase

    private val noteId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val deviceId = "11111111-1111-4111-8111-111111111111"
    private val versionId = "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val itemId = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"
    private val labelId = "dddddddd-dddd-4ddd-8ddd-dddddddddddd"
    private val at = Instant.parse("2025-03-01T08:00:00.123Z")
    private val items = listOf(ChecklistItem(id = itemId, text = "Milk", position = 1.5))

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() = db.close()

    @Test
    fun notesRoundTrip() = runTest {
        val guest = NoteEntity(
            id = noteId, userId = null, currentVersionId = versionId, isPinned = true, isArchived = false,
            color = "yellow", trashedAt = null, sortPosition = null, createdAt = at, updatedAt = at,
            serverUpdatedAt = null,
        )
        db.noteDao().upsertNote(guest)
        assertEquals(guest, db.noteDao().getNote(noteId))

        val synced = guest.copy(userId = "u1", trashedAt = at, sortPosition = 2.0, serverUpdatedAt = at)
        db.noteDao().upsertNote(synced)
        assertEquals(synced, db.noteDao().getNote(noteId))
    }

    @Test
    fun versionsRoundTripAndAreNeverReplaced() = runTest {
        val text = NoteVersionEntity(
            id = versionId, noteId = noteId, parentVersionId = null, deviceId = deviceId, kind = NoteKind.TEXT,
            title = "Groceries", body = "Milk\nEggs", checklistItems = null, createdAt = at, receivedAt = null,
        )
        val checklist = text.copy(
            id = "bbbbbbb2-bbbb-4bbb-8bbb-bbbbbbbbbbbb", parentVersionId = versionId, kind = NoteKind.CHECKLIST,
            body = null, checklistItems = items, createdAt = at.plusSeconds(60), receivedAt = at.plusSeconds(61),
        )
        db.noteDao().insertVersion(text)
        db.noteDao().insertVersion(checklist)
        db.noteDao().insertVersion(text.copy(title = "Changed"))

        assertEquals(text, db.noteDao().getVersion(versionId))
        assertEquals(listOf(checklist, text), db.noteDao().getVersions(noteId))
    }

    @Test
    fun draftsAndTicksRoundTrip() = runTest {
        val draft = DraftEntity(
            noteId = noteId, deviceId = deviceId, baseVersionId = versionId, kind = NoteKind.CHECKLIST,
            title = "Groceries", body = null, checklistItems = items, updatedAt = at,
        )
        db.noteDao().upsertDraft(draft)
        db.noteDao().upsertDraft(draft.copy(deviceId = "22222222-2222-4222-8222-222222222222", title = "Other"))
        assertEquals(draft, db.noteDao().getDraft(noteId, deviceId))

        val tick = ChecklistTickEntity(noteId = noteId, itemId = itemId, ticked = true, updatedAt = at)
        db.noteDao().upsertTick(tick)
        db.noteDao().upsertTick(tick.copy(ticked = false, updatedAt = at.plusSeconds(5)))
        assertEquals(listOf(tick.copy(ticked = false, updatedAt = at.plusSeconds(5))), db.noteDao().getTicks(noteId))
    }

    @Test
    fun conflictsRoundTrip() = runTest {
        val open = ConflictEntity(
            id = "ffffffff-ffff-4fff-8fff-ffffffffffff", noteId = noteId, mergedVersionId = versionId,
            conflictingVersionId = "bbbbbbb3-bbbb-4bbb-8bbb-bbbbbbbbbbbb", detectedAt = at, resolvedAt = null,
            chosenVersionId = null,
        )
        db.conflictDao().upsert(open)
        assertEquals(open, db.conflictDao().get(open.id))

        val resolved = open.copy(resolvedAt = at.plusSeconds(10), chosenVersionId = versionId)
        db.conflictDao().upsert(resolved)
        assertEquals(resolved, db.conflictDao().get(open.id))
    }

    @Test
    fun historyEventsRoundTrip() = runTest {
        val labelAdded = HistoryEventEntity(
            id = "e1", noteId = noteId, deviceId = deviceId, type = HistoryEventType.LABEL_ADDED,
            payload = JsonObject(mapOf("label_id" to JsonPrimitive(labelId))), occurredAt = at,
        )
        val autoArchived = HistoryEventEntity(
            id = "e2", noteId = noteId, deviceId = null, type = HistoryEventType.AUTO_ARCHIVED,
            payload = null, occurredAt = at.plusSeconds(1),
        )
        db.historyDao().upsert(labelAdded)
        db.historyDao().upsert(autoArchived)
        assertEquals(listOf(autoArchived, labelAdded), db.historyDao().getForNote(noteId))
    }

    @Test
    fun labelsAndNoteLabelsRoundTrip() = runTest {
        val label = LabelEntity(id = labelId, userId = null, name = "Home", updatedAt = at)
        db.labelDao().upsertLabel(label)
        assertEquals(label, db.labelDao().getLabel(labelId))

        val noteLabel = NoteLabelEntity(noteId = noteId, labelId = labelId, isRemoved = false, updatedAt = at)
        db.labelDao().upsertNoteLabel(noteLabel)
        db.labelDao().upsertNoteLabel(noteLabel.copy(isRemoved = true))
        assertEquals(noteLabel.copy(isRemoved = true), db.labelDao().getNoteLabel(noteId, labelId))
    }

    @Test
    fun remindersRoundTrip() = runTest {
        val reminder = ReminderEntity(
            noteId = noteId, userId = null, fireAt = at, repeatInterval = "P1D", lastFiredAt = null,
            dismissedAt = null, pushSentAt = null, updatedAt = at,
        )
        db.reminderDao().upsert(reminder)
        assertEquals(reminder, db.reminderDao().get(noteId))

        val fired = reminder.copy(repeatInterval = null, lastFiredAt = at, dismissedAt = at, pushSentAt = at)
        db.reminderDao().upsert(fired)
        assertEquals(fired, db.reminderDao().get(noteId))
    }

    @Test
    fun outboxQueuesInOrderAndMarksSent() = runTest {
        fun row(id: String, createdAt: Instant) = OutboxEntity(
            id = id, userId = null, entityType = EntityType.NOTE_LABEL, entityId = noteId, op = ChangeOp.CREATE,
            payload = JsonObject(mapOf("note_id" to JsonPrimitive(noteId), "is_removed" to JsonPrimitive(false))),
            createdAt = createdAt, status = OutboxStatus.PENDING, attempts = 0, lastError = null,
        )
        val later = row("o2", at.plusSeconds(1))
        val first = row("o1", at)
        db.outboxDao().insert(later)
        db.outboxDao().insert(first)

        assertEquals(listOf(first, later), db.outboxDao().getPending(limit = 100))
        assertEquals(2, db.outboxDao().countPending())

        db.outboxDao().markSent(listOf("o1"))
        assertEquals(listOf(later), db.outboxDao().getPending(limit = 100))
        assertEquals(1, db.outboxDao().countPending())
    }

    @Test
    fun localSyncStateRoundTrip() = runTest {
        assertNull(db.localSyncStateDao().get(deviceId))

        val guest = LocalSyncStateEntity(deviceId = deviceId, userId = null, bookmark = 0, lastSyncAt = null)
        db.localSyncStateDao().upsert(guest)
        assertEquals(guest, db.localSyncStateDao().get(deviceId))

        val synced = guest.copy(userId = "u1", bookmark = 42, lastSyncAt = at)
        db.localSyncStateDao().upsert(synced)
        assertEquals(synced, db.localSyncStateDao().get(deviceId))
    }
}
