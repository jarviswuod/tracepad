package com.tracepad.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.BoardSort
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class NoteRepositoryTest {
    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private var now = Instant.parse("2025-03-01T08:00:00Z")
    private var ids = 0
    private val device = "11111111-1111-4111-8111-111111111111"
    private val otherDevice = "22222222-2222-4222-8222-222222222222"

    private fun text(title: String?, body: String?) = TextContent(title, body)
    private val empty = text(null, null)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db, clock = { now }, newId = { "id-${++ids}" })
    }

    @After
    fun close() = db.close()

    private fun tick(seconds: Long = 1) {
        now = now.plusSeconds(seconds)
    }

    private suspend fun pending() = db.outboxDao().getAllPending()

    /** A note with one version, made the way the editor makes it. */
    private suspend fun createNote(noteId: String, title: String, body: String? = null): String {
        val result = repo.commit(noteId, device, null, empty, text(title, body)) as CommitResult.Cut
        tick()
        return result.versionId
    }

    // ---- Draft to version ----

    @Test
    fun deviceIdIsMadeOnceAndKept() = runTest {
        val first = repo.deviceId()
        assertEquals(first, repo.deviceId())
        assertEquals(first, NoteRepository(db).deviceId())
        assertEquals(first, db.localSyncStateDao().get(first)?.deviceId)
    }

    @Test
    fun draftIsSavedWithOneOutboxRowAndNoVersion() = runTest {
        repo.saveDraft("n1", device, null, text("Groceries", "Milk"))
        val draft = db.noteDao().getDraft("n1", device)!!
        assertEquals("Groceries", draft.title)
        assertEquals("Milk", draft.body)
        assertNull(db.noteDao().getNote("n1"))
        assertTrue(db.noteDao().getVersions("n1").isEmpty())
        val rows = pending()
        assertEquals(1, rows.size)
        assertEquals(EntityType.DRAFT, rows[0].entityType)
        assertEquals(ChangeOp.CREATE, rows[0].op)
        assertEquals(JsonPrimitive(device), rows[0].payload["device_id"])
    }

    @Test
    fun aNewerDraftReplacesTheUnsentRowAndAnIdenticalOneQueuesNothing() = runTest {
        repo.saveDraft("n1", device, null, text("A", null))
        tick()
        repo.saveDraft("n1", device, null, text("AB", null))
        tick()
        repo.saveDraft("n1", device, null, text("AB", null))
        val rows = pending()
        assertEquals(1, rows.size)
        assertEquals(ChangeOp.UPDATE, rows[0].op)
        assertEquals("AB", rows[0].payload["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun leavingANewNoteCutsTheFirstVersionWithNoParentInOneGo() = runTest {
        repo.saveDraft("n1", device, null, text("Groceries", "Milk"))
        tick()
        val result = repo.commit("n1", device, null, empty, text("Groceries", "Milk"))
        val versionId = (result as CommitResult.Cut).versionId
        val note = db.noteDao().getNote("n1")!!
        val version = db.noteDao().getVersion(versionId)!!
        assertEquals(versionId, note.currentVersionId)
        assertNull(version.parentVersionId)
        assertEquals(device, version.deviceId)
        assertNull(db.noteDao().getDraft("n1", device))
        // The unsent draft row is dropped. A new note queues its version and its note row.
        assertEquals(
            listOf(EntityType.VERSION to ChangeOp.CREATE, EntityType.NOTE to ChangeOp.CREATE),
            pending().map { it.entityType to it.op },
        )
    }

    @Test
    fun anEditsParentIsTheOpenedVersion() = runTest {
        val first = createNote("n1", "One")
        repo.saveDraft("n1", device, first, text("Two", null))
        tick()
        val second = (repo.commit("n1", device, first, text("One", null), text("Two", null)) as CommitResult.Cut).versionId
        assertEquals(first, db.noteDao().getVersion(second)!!.parentVersionId)
        assertEquals(second, db.noteDao().getNote("n1")!!.currentVersionId)
        assertEquals(2, db.noteDao().getVersions("n1").size)
        // An edit sends the version, then the draft delete so other devices drop it too.
        val tail = pending().takeLast(2).map { it.entityType to it.op }
        assertEquals(listOf(EntityType.VERSION to ChangeOp.CREATE, EntityType.DRAFT to ChangeOp.DELETE), tail)
    }

    @Test
    fun anEmptyNewNoteIsThrownAway() = runTest {
        repo.saveDraft("n1", device, null, text("x", null))
        assertEquals(CommitResult.Discard, repo.commit("n1", device, null, empty, text("", "")))
        assertNull(db.noteDao().getNote("n1"))
        assertNull(db.noteDao().getDraft("n1", device))
        assertTrue(pending().isEmpty())
    }

    @Test
    fun unchangedTextCutsNoVersion() = runTest {
        val first = createNote("n1", "One")
        repo.saveDraft("n1", device, first, text("One!", null))
        tick()
        assertEquals(CommitResult.Unchanged, repo.commit("n1", device, first, text("One", null), text("One", null)))
        assertEquals(1, db.noteDao().getVersions("n1").size)
        assertNull(db.noteDao().getDraft("n1", device))
    }

    // ---- Crash recovery ----

    @Test
    fun aLeftoverDraftBecomesOneVersionWithTheRightParent() = runTest {
        val deviceId = repo.deviceId()
        val first = (repo.commit("n1", deviceId, null, empty, text("One", null)) as CommitResult.Cut).versionId
        tick()
        repo.saveDraft("n1", deviceId, first, text("One and more", null))
        tick()
        repo.recoverLeftoverDrafts()
        repo.recoverLeftoverDrafts()
        val versions = db.noteDao().getVersions("n1")
        assertEquals(2, versions.size)
        val recovered = versions.first()
        assertEquals("One and more", recovered.title)
        assertEquals(first, recovered.parentVersionId)
        assertEquals(recovered.id, db.noteDao().getNote("n1")!!.currentVersionId)
        assertNull(db.noteDao().getDraft("n1", deviceId))
    }

    @Test
    fun aLeftoverDraftOfANewNoteMakesTheNote() = runTest {
        val deviceId = repo.deviceId()
        repo.saveDraft("n1", deviceId, null, text(null, "Typed before the crash"))
        repo.recoverLeftoverDrafts()
        assertEquals("Typed before the crash", repo.getListedNote("n1")!!.version.body)
    }

    @Test
    fun aLeftoverDraftWithUnchangedTextCutsNoVersion() = runTest {
        val deviceId = repo.deviceId()
        val first = (repo.commit("n1", deviceId, null, empty, text("One", null)) as CommitResult.Cut).versionId
        repo.saveDraft("n1", deviceId, first, text("One", null))
        repo.recoverLeftoverDrafts()
        assertEquals(1, db.noteDao().getVersions("n1").size)
        assertNull(db.noteDao().getDraft("n1", deviceId))
    }

    @Test
    fun recoveryLeavesOtherDevicesDrafts() = runTest {
        repo.deviceId()
        val other = DraftEntity(
            noteId = "n1", deviceId = otherDevice, baseVersionId = null, kind = com.tracepad.domain.NoteKind.TEXT,
            title = "Laptop", body = null, checklistItems = null, updatedAt = now,
        )
        db.noteDao().upsertDraft(other)
        repo.recoverLeftoverDrafts()
        assertEquals(other, db.noteDao().getDraft("n1", otherDevice))
        assertNull(db.noteDao().getNote("n1"))
    }

    @Test
    fun startupRemovesExpiredTrashBeforeRecoveringDrafts() = runTest {
        val deviceId = repo.deviceId()
        val first = (repo.commit("n1", deviceId, null, empty, text("Old", null)) as CommitResult.Cut).versionId
        repo.moveToTrash("n1", deviceId)
        repo.saveDraft("n1", deviceId, first, text("Old, edited", null))
        now = now.plus(Duration.ofDays(31))
        repo.startupLocalCleanup()
        assertNull(db.noteDao().getNote("n1"))
        assertTrue(db.noteDao().getVersions("n1").isEmpty())
        assertNull(db.noteDao().getDraft("n1", deviceId))
    }

    // ---- Board ----

    @Test
    fun boardPutsPinnedFirstAndSortsBothWays() = runTest {
        createNote("a", "A") // oldest created
        createNote("b", "B")
        createNote("c", "C") // newest created
        // Editing "a" makes it the most recently edited.
        val aVersion = db.noteDao().getNote("a")!!.currentVersionId
        repo.commit("a", device, aVersion, text("A", null), text("A2", null))
        tick()
        db.noteDao().upsertNote(db.noteDao().getNote("b")!!.copy(isPinned = true))

        fun ids(cards: List<BoardCard>) = cards.map { it.note.id }
        assertEquals(listOf("b", "a", "c"), ids(repo.listBoard(BoardView.Notes, BoardSort.EDITED)))
        assertEquals(listOf("b", "c", "a"), ids(repo.listBoard(BoardView.Notes, BoardSort.CREATED)))
    }

    @Test
    fun eachViewFiltersItsNotes() = runTest {
        createNote("active", "Active")
        createNote("archived", "Archived")
        createNote("trashed", "Trashed")
        createNote("labeled", "Labeled")
        createNote("reminded", "Reminded")
        repo.setArchived("archived", true, device)
        repo.moveToTrash("trashed", device)
        db.labelDao().upsertLabel(LabelEntity("L", null, "Home", now))
        db.labelDao().upsertNoteLabel(NoteLabelEntity("labeled", "L", false, now))
        db.labelDao().upsertNoteLabel(NoteLabelEntity("archived", "L", false, now))
        db.labelDao().upsertNoteLabel(NoteLabelEntity("active", "L", true, now))
        db.reminderDao().upsert(ReminderEntity("reminded", null, now, null, null, null, null, now))

        suspend fun ids(view: BoardView) = repo.listBoard(view, BoardSort.CREATED).map { it.note.id }.toSet()
        assertEquals(setOf("active", "labeled", "reminded"), ids(BoardView.Notes))
        assertEquals(setOf("archived"), ids(BoardView.Archive))
        assertEquals(setOf("trashed"), ids(BoardView.Trash))
        assertEquals(setOf("labeled", "archived"), ids(BoardView.Label("L")))
        assertEquals(setOf("reminded"), ids(BoardView.Reminders))
        val labeled = repo.listBoard(BoardView.Notes, BoardSort.CREATED).first { it.note.id == "labeled" }
        assertEquals(listOf(CardLabel("L", "Home")), labeled.labels)
    }

    @Test
    fun archivingCutsNoVersionAndWritesHistory() = runTest {
        createNote("n1", "One")
        assertTrue(repo.setArchived("n1", true, device))
        assertFalse(repo.setArchived("n1", true, device))
        assertTrue(db.noteDao().getNote("n1")!!.isArchived)
        assertEquals(1, db.noteDao().getVersions("n1").size)
        assertEquals(listOf(HistoryEventType.ARCHIVED), db.historyDao().getForNote("n1").map { it.type })
        assertEquals(EntityType.NOTE to ChangeOp.UPDATE, pending().last().let { it.entityType to it.op })
    }

    // ---- Trash ----

    @Test
    fun trashKeepsPinArchiveAndColorAndRestorePutsItBack() = runTest {
        createNote("n1", "One")
        val before = db.noteDao().getNote("n1")!!.copy(isPinned = true, isArchived = true, color = "#fff475")
        db.noteDao().upsertNote(before)

        assertTrue(repo.moveToTrash("n1", device))
        assertFalse(repo.moveToTrash("n1", device))
        val trashed = db.noteDao().getNote("n1")!!
        assertEquals(before.copy(trashedAt = now), trashed)
        assertEquals(EntityType.NOTE to ChangeOp.UPDATE, pending().last().let { it.entityType to it.op })
        assertEquals(JsonPrimitive(now.toString()), pending().last().payload["trashed_at"])

        tick()
        assertTrue(repo.restoreFromTrash("n1", device))
        assertFalse(repo.restoreFromTrash("n1", device))
        assertEquals(before, db.noteDao().getNote("n1"))
        assertEquals(
            listOf(HistoryEventType.RESTORED, HistoryEventType.TRASHED),
            db.historyDao().getForNote("n1").map { it.type },
        )
        assertEquals(1, db.noteDao().getVersions("n1").size)
    }

    @Test
    fun trashShowsDaysLeft() = runTest {
        createNote("n1", "One")
        repo.moveToTrash("n1", device)
        assertEquals(30, repo.listBoard(BoardView.Trash, BoardSort.EDITED).single().daysLeft)
        now = now.plus(Duration.ofDays(1)).plusSeconds(1)
        assertEquals(29, repo.listBoard(BoardView.Trash, BoardSort.EDITED).single().daysLeft)
    }

    @Test
    fun deleteForeverRemovesEveryRelatedRowAndQueuesAPurge() = runTest {
        val first = createNote("n1", "One")
        repo.commit("n1", device, first, text("One", null), text("Two", null))
        createNote("keep", "Keep")
        db.noteDao().upsertTick(ChecklistTickEntity("n1", "item", true, now))
        db.noteDao().upsertDraft(
            DraftEntity("n1", otherDevice, first, com.tracepad.domain.NoteKind.TEXT, "x", null, null, now),
        )
        db.conflictDao().upsert(ConflictEntity("c1", "n1", first, "v-other", now, null, null))
        db.labelDao().upsertNoteLabel(NoteLabelEntity("n1", "L", false, now))
        db.reminderDao().upsert(ReminderEntity("n1", null, now, null, null, null, null, now))

        assertFalse("an active note is kept", repo.deleteNoteForever("n1"))
        repo.moveToTrash("n1", device)
        assertTrue(repo.deleteNoteForever("n1"))

        assertNull(db.noteDao().getNote("n1"))
        assertTrue(db.noteDao().getVersions("n1").isEmpty())
        assertTrue(db.noteDao().getTicks("n1").isEmpty())
        assertNull(db.noteDao().getDraft("n1", otherDevice))
        assertNull(db.conflictDao().get("c1"))
        assertTrue(db.historyDao().getForNote("n1").isEmpty())
        assertNull(db.labelDao().getNoteLabel("n1", "L"))
        assertNull(db.reminderDao().get("n1"))
        val purge = pending().last()
        assertEquals(Triple(EntityType.NOTE, "n1", ChangeOp.PURGE), Triple(purge.entityType, purge.entityId, purge.op))
        assertNotNull(repo.getListedNote("keep"))
    }

    @Test
    fun emptyTrashRemovesOnlyTrashedNotes() = runTest {
        createNote("a", "A")
        createNote("b", "B")
        createNote("c", "C")
        repo.moveToTrash("a", device)
        repo.moveToTrash("b", device)
        assertEquals(2, repo.emptyTrash())
        assertEquals(listOf("c"), db.noteDao().getAllNotes().map { it.id })
        assertEquals(0, repo.emptyTrash())
    }

    @Test
    fun thirtyDayCleanupRemovesOnlyNotesPastThirtyDays() = runTest {
        createNote("old", "Old")
        createNote("edge", "Edge")
        createNote("active", "Active")
        val start = now
        repo.moveToTrash("old", device)
        now = start.plusSeconds(1)
        repo.moveToTrash("edge", device)
        now = start.plus(Duration.ofDays(30)).plusSeconds(1)
        // "old" is 30 days and 1 second in; "edge" is exactly 30 days in and stays.
        assertEquals(1, repo.purgeExpiredTrash())
        assertEquals(setOf("edge", "active"), db.noteDao().getAllNotes().map { it.id }.toSet())
    }

    @Test
    fun pendingOutboxIsTrackedPerNote() = runTest {
        assertFalse(repo.noteHasPendingOutbox("n1"))
        repo.saveDraft("n1", device, null, text("A", null))
        assertTrue(repo.noteHasPendingOutbox("n1"))
        assertFalse(repo.noteHasPendingOutbox("n2"))
        db.outboxDao().markSent(pending().map { it.id })
        assertFalse(repo.noteHasPendingOutbox("n1"))
    }
}
