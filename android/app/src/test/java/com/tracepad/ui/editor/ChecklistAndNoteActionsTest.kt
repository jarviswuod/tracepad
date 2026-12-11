package com.tracepad.ui.editor

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The editor's checklist, conversion, ticks, pin, color and labels, on Room in memory. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ChecklistAndNoteActionsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private val device = "11111111-1111-4111-8111-111111111111"
    private var itemIds = 0

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .setQueryCoroutineContext(dispatcher)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db)
    }

    @After
    fun close() = db.close()

    private suspend fun editor(noteId: String) =
        EditorController(repo, scope, noteId, device, repo.openNote(noteId, device), newItemId = { "item-${++itemIds}" })

    private suspend fun versions(noteId: String) = db.noteDao().getVersions(noteId)

    @Test
    fun showingCheckboxesTurnsEachLineIntoAnItemAndCutsAVersionAtOnce() = scope.runTest {
        val editor = editor("n1")
        editor.updateTitle("Shop")
        editor.updateBody("Milk\nEggs")
        editor.saveNow()
        advanceUntilIdle()

        editor.convert()
        advanceUntilIdle()
        assertTrue(editor.isChecklist)
        assertEquals(listOf("Milk", "Eggs"), editor.items.map { it.text })
        val list = versions("n1")
        assertEquals(2, list.size)
        assertEquals(NoteKind.CHECKLIST, list.first().kind)
        assertEquals(list[1].id, list.first().parentVersionId)
        assertEquals(SavingDotState.PENDING, editor.dotState)

        editor.convert()
        advanceUntilIdle()
        assertFalse(editor.isChecklist)
        assertEquals("Milk\nEggs", editor.body)
        assertEquals(3, versions("n1").size)
        assertEquals(NoteKind.TEXT, versions("n1").first().kind)
    }

    @Test
    fun itemEditsCutOneVersionOnLeaving() = scope.runTest {
        val first = editor("n1")
        first.updateBody("Milk\nEggs")
        first.convert()
        advanceUntilIdle()
        val before = versions("n1").size

        val editor = editor("n1")
        val (milk, eggs) = editor.items
        val bread = editor.addItem()!!
        editor.updateItem(bread, "Bread")
        editor.updateItem(milk.id, "Oat milk")
        editor.removeItem(eggs.id)
        editor.moveItem(bread, -1)
        advanceUntilIdle()
        assertEquals("only a draft so far", before, versions("n1").size)

        editor.leave()
        advanceUntilIdle()
        assertEquals(before + 1, versions("n1").size)
        assertEquals(listOf("Bread", "Oat milk"), versions("n1").first().checklistItems!!.map { it.text })
    }

    /** A saved checklist of [lines], opened in a fresh editor. */
    private suspend fun TestScope.savedChecklist(vararg lines: String): EditorController {
        val first = editor("n1")
        first.updateBody(lines.joinToString("\n"))
        first.convert()
        advanceUntilIdle()
        return editor("n1")
    }

    @Test
    fun enterSplitsAnItemAtTheCursorAndLeavingCutsOneVersion() = scope.runTest {
        val editor = savedChecklist("Milk", "Eggs bread", "Jam")
        val before = versions("n1").size
        val eggs = editor.items[1]
        val bread = editor.splitItem(eggs.id, 4)!!
        assertEquals(listOf("Milk", "Eggs", " bread", "Jam"), editor.items.map { it.text })
        assertEquals(bread, editor.items[2].id)
        // Enter at the end makes an empty item right after.
        val empty = editor.splitItem(editor.items.last().id, 3)!!
        assertEquals(listOf("Milk", "Eggs", " bread", "Jam", ""), editor.items.map { it.text })
        assertEquals(empty, editor.items.last().id)
        // Enter at the start pushes the whole text down and leaves an empty item above.
        editor.splitItem(editor.items.first().id, 0)
        assertEquals(listOf("", "Milk", "Eggs", " bread", "Jam", ""), editor.items.map { it.text })
        advanceUntilIdle()
        assertEquals("only a draft so far", before, versions("n1").size)
        editor.leave()
        advanceUntilIdle()
        assertEquals(before + 1, versions("n1").size)
        assertEquals(
            listOf("", "Milk", "Eggs", " bread", "Jam", ""),
            versions("n1").first().checklistItems!!.sortedBy { it.position }.map { it.text },
        )
    }

    @Test
    fun backspaceOnAnEmptyItemRemovesItKeepsTheOrderAndFocusesTheOneAbove() = scope.runTest {
        val editor = savedChecklist("Milk", "Eggs", "Jam")
        val before = versions("n1").size
        val (milk, eggs, jam) = editor.items
        val blank = editor.splitItem(eggs.id, 4)!!
        assertEquals("a non-empty item stays", null, editor.removeEmptyItem(jam.id))
        assertEquals(eggs.id, editor.removeEmptyItem(blank))
        assertEquals(listOf(milk.id, eggs.id, jam.id), editor.items.map { it.id })
        // On the first item it does nothing.
        editor.updateItem(milk.id, "")
        assertEquals(null, editor.removeEmptyItem(milk.id))
        assertEquals(listOf("", "Eggs", "Jam"), editor.items.map { it.text })
        advanceUntilIdle()
        assertEquals(before, versions("n1").size)
        editor.leave()
        advanceUntilIdle()
        assertEquals(before + 1, versions("n1").size)
        assertEquals(listOf("", "Eggs", "Jam"), versions("n1").first().checklistItems!!.sortedBy { it.position }.map { it.text })
    }

    @Test
    fun backspaceOnTheFirstTickedItemFocusesTheLastUntickedOne() = scope.runTest {
        val editor = savedChecklist("Milk", "", "Jam")
        val (milk, empty, _) = editor.items
        editor.setTicked(empty.id, true)
        advanceUntilIdle()
        val jam = editor.items[2]
        assertEquals(jam.id, editor.removeEmptyItem(empty.id))
        assertEquals(listOf(milk.id, jam.id), editor.shownItems.map { it.id })
    }

    @Test
    fun tickingMovesTheItemDownAndAddsHistoryButNoVersion() = scope.runTest {
        val editor = editor("n1")
        editor.updateBody("Milk\nEggs\nBread")
        editor.convert()
        advanceUntilIdle()
        val milk = editor.items.first()
        val count = versions("n1").size

        editor.setTicked(milk.id, true)
        advanceUntilIdle()
        assertEquals(setOf(milk.id), editor.ticked)
        assertEquals(listOf("Eggs", "Bread", "Milk"), editor.shownItems.map { it.text })
        assertEquals(count, versions("n1").size)
        assertEquals(HistoryEventType.TICKED, db.historyDao().getForNote("n1").single().type)
        assertEquals(EntityType.TICK, db.outboxDao().getAllPending().last().entityType)

        // Ticks are on the note, so a reopened editor shows them.
        assertEquals(setOf(milk.id), editor("n1").let { advanceUntilIdle(); it.ticked })

        editor.setTicked(milk.id, false)
        advanceUntilIdle()
        assertEquals(listOf("Milk", "Eggs", "Bread"), editor.shownItems.map { it.text })
        assertEquals(count, versions("n1").size)
    }

    @Test
    fun aTickOnANeverSavedChecklistSavesItFirst() = scope.runTest {
        val editor = editor("n1")
        editor.updateBody("Milk")
        editor.convert()
        // The conversion and the tick are queued together; the tick waits for the note row.
        editor.setTicked(editor.items.single().id, true)
        advanceUntilIdle()
        assertEquals(1, versions("n1").size)
        assertEquals(setOf(editor.items.single().id), repo.listTickedItemIds("n1"))
    }

    @Test
    fun pinColorAndLabelsChangeTheNoteWithoutAVersion() = scope.runTest {
        val editor = editor("n1")
        editor.updateTitle("Plans")
        editor.togglePin()
        advanceUntilIdle()
        assertEquals("pinning a new note saves it first", 1, versions("n1").size)
        assertTrue(editor.note!!.isPinned)
        assertTrue(editor.exists)

        editor.setColor("#aecbfa")
        editor.createLabel("Work")
        advanceUntilIdle()
        val work = repo.listLabels().single()
        assertEquals("#aecbfa", editor.note!!.color)
        assertEquals(setOf(work.id), editor.labelIds)

        editor.setLabel(work.id, false)
        editor.togglePin()
        advanceUntilIdle()
        assertTrue(editor.labelIds.isEmpty())
        assertFalse(editor.note!!.isPinned)

        assertEquals(1, versions("n1").size)
        // Color adds no entry. The real clock can give two entries the same millisecond, so order is not checked.
        assertEquals(
            setOf(HistoryEventType.PINNED, HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_REMOVED, HistoryEventType.UNPINNED),
            db.historyDao().getForNote("n1").map { it.type }.toSet(),
        )
        assertEquals(4, db.historyDao().getForNote("n1").size)
    }

    private suspend fun newChecklist(noteId: String) = EditorController(
        repo, scope, noteId, device, repo.openNote(noteId, device),
        newItemId = { "item-${++itemIds}" }, startAsChecklist = true,
    )

    private suspend fun assertNothingWritten(noteId: String) {
        assertNull(db.noteDao().getNote(noteId))
        assertNull(db.noteDao().getDraft(noteId, device))
        assertTrue(versions(noteId).isEmpty())
        assertTrue(db.outboxDao().getAllPending().isEmpty())
    }

    @Test
    fun aNoteStartedAsAChecklistHasOneEmptyItemAndWritesNothing() = scope.runTest {
        val editor = newChecklist("n1")
        advanceUntilIdle()
        assertTrue(editor.isChecklist)
        assertTrue(editor.opensBlank)
        assertEquals(listOf(""), editor.items.map { it.text })
        assertEquals(SavingDotState.SAVED, editor.dotState)
        assertNothingWritten("n1")
    }

    @Test
    fun leavingAnEmptyNewChecklistMakesNoNote() = scope.runTest {
        val editor = newChecklist("n1")
        editor.leave()
        advanceUntilIdle()
        assertNothingWritten("n1")
    }

    @Test
    fun anItemTypedThenClearedLeavesNoDraftAndNoNote() = scope.runTest {
        val editor = newChecklist("n1")
        val item = editor.items.single().id
        editor.updateItem(item, "Milk")
        editor.updateItem(item, "")
        advanceUntilIdle()
        assertNull(db.noteDao().getDraft("n1", device))
        editor.leave()
        advanceUntilIdle()
        assertNothingWritten("n1")
    }

    @Test
    fun typingAnItemSavesADraftThenLeavingCutsTheFirstChecklistVersion() = scope.runTest {
        val editor = newChecklist("n1")
        editor.updateItem(editor.items.single().id, "Milk")
        advanceTimeBy(DRAFT_DEBOUNCE_MS - 1)
        runCurrent()
        assertNull("no draft within 5 seconds of the keystroke", db.noteDao().getDraft("n1", device))
        advanceTimeBy(2)
        advanceUntilIdle()
        val draft = db.noteDao().getDraft("n1", device)!!
        assertEquals(NoteKind.CHECKLIST, draft.kind)
        assertEquals(listOf("Milk"), draft.checklistItems!!.map { it.text })
        assertTrue("a draft is not a version", versions("n1").isEmpty())
        assertNull(db.noteDao().getNote("n1"))

        editor.leave()
        advanceUntilIdle()
        val version = versions("n1").single()
        assertEquals(NoteKind.CHECKLIST, version.kind)
        assertNull(version.parentVersionId)
        assertNull(version.body)
        assertEquals(listOf("Milk"), version.checklistItems!!.map { it.text })
        assertEquals(version.id, db.noteDao().getNote("n1")!!.currentVersionId)
        assertNull(db.noteDao().getDraft("n1", device))
        // The note row and its first version are queued together, as for any new note.
        val versionRows = db.outboxDao().getAllPending().filter { it.entityType == EntityType.VERSION }
        assertEquals(listOf(version.id), versionRows.map { it.entityId })
        assertEquals(1, db.outboxDao().getAllPending().count { it.entityType == EntityType.NOTE && it.entityId == "n1" })
    }

    @Test
    fun ctrlSOnANewChecklistCutsItsFirstVersionAndStaysOpen() = scope.runTest {
        val editor = newChecklist("n1")
        editor.updateTitle("Shop")
        editor.saveNow()
        advanceUntilIdle()
        val version = versions("n1").single()
        assertEquals(NoteKind.CHECKLIST, version.kind)
        assertEquals("Shop", version.title)
        assertNull(version.parentVersionId)
        assertTrue(editor.exists)
        assertTrue(editor.isChecklist)
    }

    @Test
    fun noteActionsOnAnEmptyNewNoteMakeNoNote() = scope.runTest {
        val editor = editor("n1")
        editor.togglePin()
        editor.setColor("#f28b82")
        advanceUntilIdle()
        assertNull(db.noteDao().getNote("n1"))
        assertFalse(editor.exists)
        assertTrue(db.outboxDao().getAllPending().isEmpty())
    }
}
