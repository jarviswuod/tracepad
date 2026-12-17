package com.tracepad.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.BoardSort
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteContent
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import com.tracepad.domain.TextContent
import com.tracepad.domain.checklistItemsToBody
import com.tracepad.domain.textToChecklistItems
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Pin, archive, color, labels, checklists and search on the device (flow §10, §11, §12). */
@RunWith(AndroidJUnit4::class)
class NoteMetaAndSearchTest {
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

    private fun tick() {
        now = now.plusSeconds(1)
    }

    private suspend fun pending() = db.outboxDao().getAllPending()

    private suspend fun versions(noteId: String) = db.noteDao().getVersions(noteId)

    private suspend fun history(noteId: String) = db.historyDao().getForNote(noteId)

    private suspend fun create(noteId: String, content: NoteContent): String {
        val id = (repo.commit(noteId, device, null, TextContent(null, null), content) as CommitResult.Cut).versionId
        tick()
        return id
    }

    private suspend fun createText(noteId: String, title: String?, body: String? = null) =
        create(noteId, TextContent(title, body))

    private suspend fun edit(noteId: String, next: NoteContent): String {
        val current = repo.getListedNote(noteId)!!.version
        val id = (repo.commit(noteId, device, current.id, versionContent(current), next) as CommitResult.Cut).versionId
        tick()
        return id
    }

    private fun item(id: String, text: String, position: Int) = ChecklistItem(id, text, position.toDouble())

    /** The next outbox row's id is taken, so the write fails partway and must leave nothing behind. */
    private suspend fun blockOutboxId(offset: Int) {
        db.outboxDao().insert(
            OutboxEntity(
                id = "id-${ids + offset}", userId = null, entityType = EntityType.NOTE, entityId = "blocker",
                op = ChangeOp.UPDATE, payload = JsonObject(emptyMap()), createdAt = now, status = OutboxStatus.SENT,
                attempts = 0, lastError = null,
            ),
        )
    }

    private suspend fun assertFailsAndWritesNothing(write: suspend () -> Unit) {
        try {
            write()
            fail("the outbox insert should have failed")
        } catch (expected: Exception) {
            // The rollback is what is checked by the caller.
        }
    }

    // ---- Pin, archive, color ----

    @Test
    fun pinAndUnpinWriteHistoryAndANoteRowButNoVersion() = runTest {
        createText("n1", "One")
        val before = pending().size
        assertTrue(repo.setPinned("n1", true, device))
        assertFalse("already pinned", repo.setPinned("n1", true, device))
        assertTrue(db.noteDao().getNote("n1")!!.isPinned)
        tick()
        assertTrue(repo.setPinned("n1", false, device))
        assertFalse(db.noteDao().getNote("n1")!!.isPinned)

        assertEquals(1, versions("n1").size)
        assertEquals(listOf(HistoryEventType.UNPINNED, HistoryEventType.PINNED), history("n1").map { it.type })
        val rows = pending().drop(before)
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.entityType == EntityType.NOTE && it.op == ChangeOp.UPDATE && it.entityId == "n1" })
        assertEquals(JsonPrimitive(true), rows[0].payload["is_pinned"])
        assertEquals(JsonPrimitive(false), rows[1].payload["is_pinned"])
        assertFalse("a missing note is left alone", repo.setPinned("missing", true, device))
    }

    @Test
    fun pinWritesNothingWhenItsOutboxRowFails() = runTest {
        createText("n1", "One")
        blockOutboxId(offset = 2) // history id, then the outbox id
        assertFailsAndWritesNothing { repo.setPinned("n1", true, device) }
        assertFalse(db.noteDao().getNote("n1")!!.isPinned)
        assertTrue(history("n1").isEmpty())
    }

    @Test
    fun archiveAndUnarchiveWriteHistoryAndNoVersion() = runTest {
        createText("n1", "One")
        assertTrue(repo.setArchived("n1", true, device))
        tick()
        assertTrue(repo.setArchived("n1", false, device))
        assertEquals(1, versions("n1").size)
        assertEquals(listOf(HistoryEventType.UNARCHIVED, HistoryEventType.ARCHIVED), history("n1").map { it.type })
        assertEquals(JsonPrimitive(false), pending().last().payload["is_archived"])
    }

    @Test
    fun colorChangesTheNoteAndQueuesItButAddsNoHistoryOrVersion() = runTest {
        createText("n1", "One")
        val before = pending().size
        assertTrue(repo.setColor("n1", "#f28b82"))
        assertFalse("the same color", repo.setColor("n1", "#f28b82"))
        assertEquals("#f28b82", db.noteDao().getNote("n1")!!.color)
        assertTrue(repo.setColor("n1", null))
        assertNull(db.noteDao().getNote("n1")!!.color)

        assertTrue(history("n1").isEmpty())
        assertEquals(1, versions("n1").size)
        val rows = pending().drop(before)
        assertEquals(listOf(JsonPrimitive("#f28b82"), kotlinx.serialization.json.JsonNull), rows.map { it.payload["color"] })
        assertTrue(rows.all { it.entityType == EntityType.NOTE && it.op == ChangeOp.UPDATE })
        assertFalse(repo.setColor("missing", "#f28b82"))
    }

    // ---- Labels ----

    @Test
    fun createLabelRefusesBlankAndTakenNamesAndAddsNoHistory() = runTest {
        val work = repo.createLabel("  Work ")!!
        assertEquals("Work", work.name)
        assertNull(repo.createLabel("   "))
        assertNull("case is ignored", repo.createLabel("work"))
        assertEquals(listOf(work), repo.listLabels())
        val row = pending().single()
        assertEquals(EntityType.LABEL to ChangeOp.CREATE, row.entityType to row.op)
        assertEquals(work.id, row.entityId)
        assertEquals(labelPayload(work), row.payload)
        assertTrue(db.historyDao().getForNote(work.id).isEmpty())
    }

    @Test
    fun renameLabelChangesEveryNoteAndAddsNoHistoryPerNote() = runTest {
        createText("n1", "One")
        createText("n2", "Two")
        val label = repo.createLabel("Work")!!
        repo.addLabelToNote("n1", label.id, device)
        repo.addLabelToNote("n2", label.id, device)
        repo.createLabel("Home")
        val historyBefore = history("n1").size + history("n2").size
        tick()

        val renamed = repo.renameLabel(label.id, "Office")!!
        assertEquals("Office", renamed.name)
        assertEquals(now, renamed.updatedAt)
        assertNull("taken, case ignored", repo.renameLabel(label.id, "home"))
        assertNull("blank", repo.renameLabel(label.id, " "))
        assertNull("missing", repo.renameLabel("missing", "Other"))
        assertEquals("the same name is kept", renamed, repo.renameLabel(label.id, "Office"))

        assertEquals(historyBefore, history("n1").size + history("n2").size)
        val chips = repo.listBoard(BoardView.Notes, BoardSort.EDITED).map { it.labels.single().name }
        assertEquals(listOf("Office", "Office"), chips)
        val row = pending().last()
        assertEquals(EntityType.LABEL to ChangeOp.UPDATE, row.entityType to row.op)
        assertEquals(JsonPrimitive("Office"), row.payload["name"])
    }

    @Test
    fun addAndRemoveALabelWriteTheJoinHistoryAndOutboxButNoVersion() = runTest {
        createText("n1", "One")
        val label = repo.createLabel("Work")!!
        val before = pending().size

        assertTrue(repo.addLabelToNote("n1", label.id, device))
        assertFalse("already on the note", repo.addLabelToNote("n1", label.id, device))
        assertEquals(setOf(label.id), repo.listActiveLabelIds("n1"))
        tick()
        assertTrue(repo.removeLabelFromNote("n1", label.id, device))
        assertFalse("already removed", repo.removeLabelFromNote("n1", label.id, device))
        assertTrue(repo.listActiveLabelIds("n1").isEmpty())
        val removed = db.labelDao().getNoteLabel("n1", label.id)!!
        assertTrue("the join stays, flagged", removed.isRemoved)
        tick()
        assertTrue("a removed join can be added again", repo.addLabelToNote("n1", label.id, device))

        assertEquals(1, versions("n1").size)
        val events = history("n1").reversed()
        assertEquals(
            listOf(HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_REMOVED, HistoryEventType.LABEL_ADDED),
            events.map { it.type },
        )
        assertTrue(events.all { it.payload == JsonObject(mapOf("label_id" to JsonPrimitive(label.id))) })
        val rows = pending().drop(before)
        assertEquals(listOf(ChangeOp.CREATE, ChangeOp.UPDATE, ChangeOp.UPDATE), rows.map { it.op })
        assertTrue(rows.all { it.entityType == EntityType.NOTE_LABEL && it.entityId == "n1" })
        assertEquals(JsonPrimitive(true), rows[1].payload["is_removed"])
        assertEquals(JsonPrimitive(label.id), rows[1].payload["label_id"])
        assertFalse("a missing label", repo.addLabelToNote("n1", "missing", device))
        assertFalse("a missing note", repo.addLabelToNote("missing", label.id, device))
    }

    @Test
    fun addingALabelWritesNothingWhenItsOutboxRowFails() = runTest {
        createText("n1", "One")
        val label = repo.createLabel("Work")!!
        blockOutboxId(offset = 2)
        assertFailsAndWritesNothing { repo.addLabelToNote("n1", label.id, device) }
        assertNull(db.labelDao().getNoteLabel("n1", label.id))
        assertTrue(history("n1").isEmpty())
    }

    @Test
    fun deletingALabelRemovesItFromEveryNoteAndKeepsTheNotes() = runTest {
        createText("n1", "One")
        createText("n2", "Two")
        val label = repo.createLabel("Work")!!
        repo.addLabelToNote("n1", label.id, device)
        repo.addLabelToNote("n2", label.id, device)
        repo.removeLabelFromNote("n2", label.id, device)
        tick()

        assertTrue(repo.deleteLabel(label.id, device))
        assertFalse(repo.deleteLabel(label.id, device))

        assertNull(db.labelDao().getLabel(label.id))
        assertTrue(db.labelDao().getNoteLabelsForLabel(label.id).isEmpty())
        assertNotNull(db.noteDao().getNote("n1"))
        assertNotNull(db.noteDao().getNote("n2"))
        assertEquals(1, versions("n1").size)
        assertEquals(1, versions("n2").size)
        assertEquals("only the note that still had it", HistoryEventType.LABEL_REMOVED, history("n1").first().type)
        assertEquals(now, history("n1").first().occurredAt)
        assertEquals(2, history("n2").size)
        val row = pending().last()
        assertEquals(EntityType.LABEL to ChangeOp.DELETE, row.entityType to row.op)
        assertEquals(label.id, row.entityId)
        assertTrue(repo.listBoard(BoardView.Notes, BoardSort.EDITED).all { it.labels.isEmpty() })
    }

    // ---- Checklists ----

    @Test
    fun turningTextIntoAChecklistAndBackCutsAVersionEachWay() = runTest {
        val first = createText("n1", "Shop", "Milk\nEggs\n")
        var n = 0
        val items = textToChecklistItems("Milk\nEggs\n") { "item-${++n}" }
        val second = edit("n1", ChecklistContent("Shop", items))
        val asList = db.noteDao().getVersion(second)!!
        assertEquals(first, asList.parentVersionId)
        assertEquals(NoteKind.CHECKLIST, asList.kind)
        assertNull(asList.body)
        assertEquals(listOf("Milk", "Eggs"), asList.checklistItems!!.map { it.text })

        val third = edit("n1", TextContent("Shop", checklistItemsToBody(asList.checklistItems!!)))
        val asText = db.noteDao().getVersion(third)!!
        assertEquals(second, asText.parentVersionId)
        assertEquals(NoteKind.TEXT, asText.kind)
        assertEquals("Milk\nEggs", asText.body)
        assertNull(asText.checklistItems)
        assertEquals(3, versions("n1").size)
        assertTrue(pending().filter { it.entityType == EntityType.VERSION }.size == 3)
    }

    @Test
    fun addingRemovingRewordingOrReorderingItemsCutsAVersion() = runTest {
        val start = listOf(item("a", "Milk", 0), item("b", "Eggs", 1))
        create("n1", ChecklistContent("Shop", start))
        val edits = listOf(
            start + item("c", "Bread", 2),
            listOf(item("a", "Milk", 0), item("c", "Bread", 2)),
            listOf(item("a", "Oat milk", 0), item("c", "Bread", 2)),
            listOf(item("a", "Oat milk", 1), item("c", "Bread", 0)),
        )
        for (items in edits) edit("n1", ChecklistContent("Shop", items))
        assertEquals(5, versions("n1").size)
        assertEquals(listOf("Bread", "Oat milk"), repo.getListedNote("n1")!!.version.checklistItems!!.map { it.text })
        val unchanged = repo.commit(
            "n1", device, repo.getListedNote("n1")!!.version.id,
            ChecklistContent("Shop", listOf(item("c", "Bread", 0), item("a", "Oat milk", 1))),
            ChecklistContent("Shop", listOf(item("c", "Bread", 5), item("a", "Oat milk", 9))),
        )
        assertEquals("position gaps are not a change", CommitResult.Unchanged, unchanged)
    }

    @Test
    fun tickingAddsHistoryAndATickRowButNoVersion() = runTest {
        create("n1", ChecklistContent("Shop", listOf(item("a", "Milk", 0), item("b", "Eggs", 1))))
        val before = pending().size
        val updatedAt = db.noteDao().getNote("n1")!!.updatedAt

        assertFalse("unticking an unticked item", repo.setChecklistTick("n1", "a", false, device))
        assertTrue(repo.setChecklistTick("n1", "a", true, device))
        assertFalse("already ticked", repo.setChecklistTick("n1", "a", true, device))
        assertEquals(setOf("a"), repo.listTickedItemIds("n1"))
        tick()
        assertTrue(repo.setChecklistTick("n1", "a", false, device))
        assertTrue(repo.listTickedItemIds("n1").isEmpty())

        assertEquals(1, versions("n1").size)
        assertEquals(updatedAt, db.noteDao().getNote("n1")!!.updatedAt)
        val events = history("n1").reversed()
        assertEquals(listOf(HistoryEventType.TICKED, HistoryEventType.UNTICKED), events.map { it.type })
        assertTrue(events.all { it.payload == JsonObject(mapOf("item_id" to JsonPrimitive("a"))) })
        val rows = pending().drop(before)
        assertEquals(listOf(ChangeOp.CREATE, ChangeOp.UPDATE), rows.map { it.op })
        assertTrue(rows.all { it.entityType == EntityType.TICK && it.entityId == "n1" })
        assertEquals(tickPayload(db.noteDao().getTick("n1", "a")!!), rows.last().payload)
        assertFalse("a missing note", repo.setChecklistTick("missing", "a", true, device))
    }

    @Test
    fun boardAndSearchCardsCarryEachChecklistsTickedItemIds() = runTest {
        create("list", ChecklistContent("Shop", listOf(item("a", "Milk", 0), item("b", "Eggs", 1), item("c", "Tea", 2))))
        create("other", ChecklistContent("Shop too", listOf(item("x", "Bread", 0))))
        createText("text", "Shop notes", "Milk")
        repo.setChecklistTick("list", "a", true, device)
        repo.setChecklistTick("list", "c", true, device)
        tick()
        repo.setChecklistTick("list", "c", false, device)
        val expected = mapOf("list" to setOf("a"), "other" to emptySet(), "text" to emptySet<String>())
        val board = repo.listBoard(BoardView.Notes, BoardSort.CREATED)
        assertEquals(expected, board.associate { it.note.id to it.tickedItemIds })
        val found = repo.searchBoard("shop", false, null, BoardSort.CREATED)
        assertEquals(expected, found.associate { it.note.id to it.tickedItemIds })
    }

    @Test
    fun aTickWritesNothingWhenItsOutboxRowFails() = runTest {
        create("n1", ChecklistContent("Shop", listOf(item("a", "Milk", 0))))
        blockOutboxId(offset = 2)
        assertFailsAndWritesNothing { repo.setChecklistTick("n1", "a", true, device) }
        assertNull(db.noteDao().getTick("n1", "a"))
        assertTrue(history("n1").isEmpty())
    }

    // ---- Search ----

    private suspend fun search(
        query: String,
        includeArchived: Boolean = false,
        labelId: String? = null,
    ): List<String> = repo.searchBoard(query, includeArchived, labelId, BoardSort.CREATED).map { it.note.id }

    @Test
    fun searchMatchesTheCurrentTitleBodyAndItemsIgnoringCase() = runTest {
        createText("title", "Apple pie")
        createText("body", null, "Buy APPLES today")
        create("items", ChecklistContent("Shop", listOf(item("a", "Green apple", 0))))
        createText("other", "Pears", "nothing here")

        assertEquals(listOf("items", "body", "title"), search("apple"))
        assertEquals(listOf("items", "body", "title"), search("  aPPle "))
        assertTrue("a blank query matches nothing", search("   ").isEmpty())
        assertTrue("no notes match", search("banana").isEmpty())
    }

    @Test
    fun searchReadsOnlyItemTextNotTheStoredKeysOrIds() = runTest {
        create("list", ChecklistContent(null, listOf(item("abc-123", "Milk", 0))))
        assertTrue(search("text").isEmpty())
        assertTrue(search("position").isEmpty())
        assertTrue(search("abc-123").isEmpty())
        assertTrue(search("0.0").isEmpty())
        assertEquals(listOf("list"), search("milk"))
    }

    @Test
    fun searchTreatsLikeWildcardsQuotesAndBackslashesAsText() = runTest {
        createText("percent", "50% off")
        createText("underscore", "snake_case")
        createText("plain", "500 off snakeXcase")
        create("quoted", ChecklistContent(null, listOf(item("q", "say \"hi\" C:\\temp", 0))))

        assertEquals(listOf("percent"), search("50%"))
        assertEquals(listOf("underscore"), search("e_c"))
        assertEquals(listOf("quoted"), search("\"hi\""))
        assertEquals(listOf("quoted"), search("c:\\TEMP"))
    }

    @Test
    fun searchSkipsOldVersions() = runTest {
        createText("n1", "Apple")
        edit("n1", TextContent("Pear", null))
        assertTrue(search("apple").isEmpty())
        assertEquals(listOf("n1"), search("pear"))
    }

    @Test
    fun archivedNotesNeedTheSwitchAndTrashIsNeverSearched() = runTest {
        createText("active", "Apple one")
        createText("archived", "Apple two")
        createText("trashed", "Apple three")
        createText("both", "Apple four")
        repo.setArchived("archived", true, device)
        repo.moveToTrash("trashed", device)
        repo.setArchived("both", true, device)
        repo.moveToTrash("both", device)

        assertEquals(listOf("active"), search("apple"))
        val withArchived = repo.searchBoard("apple", true, null, BoardSort.CREATED)
        assertEquals(listOf("archived", "active"), withArchived.map { it.note.id })
        assertEquals("archived results can be marked", listOf(true, false), withArchived.map { it.note.isArchived })
    }

    @Test
    fun searchInsideALabelCoversOnlyThatLabel() = runTest {
        createText("work", "Apple report")
        createText("home", "Apple crumble")
        createText("removed", "Apple old")
        createText("archivedWork", "Apple archive")
        val work = repo.createLabel("Work")!!
        val home = repo.createLabel("Home")!!
        repo.addLabelToNote("work", work.id, device)
        repo.addLabelToNote("home", home.id, device)
        repo.addLabelToNote("removed", work.id, device)
        repo.removeLabelFromNote("removed", work.id, device)
        repo.addLabelToNote("archivedWork", work.id, device)
        repo.setArchived("archivedWork", true, device)

        assertEquals(listOf("work"), search("apple", labelId = work.id))
        assertEquals(listOf("archivedWork", "work"), search("apple", includeArchived = true, labelId = work.id))
        assertEquals(listOf("home"), search("apple", labelId = home.id))
        assertEquals("outside a label, every note", listOf("removed", "home", "work"), search("apple"))
    }

    @Test
    fun searchResultsKeepPinnedFirstAndTheirChips() = runTest {
        createText("a", "Apple a")
        createText("b", "Apple b")
        repo.setPinned("a", true, device)
        val label = repo.createLabel("Fruit")!!
        repo.addLabelToNote("b", label.id, device)
        val cards = repo.searchBoard("apple", false, null, BoardSort.CREATED)
        assertEquals(listOf("a", "b"), cards.map { it.note.id })
        assertEquals(listOf(CardLabel(label.id, "Fruit")), cards[1].labels)
    }
}
