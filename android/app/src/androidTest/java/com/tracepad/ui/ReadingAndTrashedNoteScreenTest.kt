package com.tracepad.ui

import android.text.format.DateFormat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.BoardView
import com.tracepad.domain.BoardSort
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.CANT_EDIT_IN_TRASH
import com.tracepad.ui.board.TRASHED_NOTE_BOTTOM_BAR_TAG
import com.tracepad.ui.board.TRASHED_NOTE_MORE_SHEET_TAG
import com.tracepad.ui.board.TRASHED_NOTE_TAG
import com.tracepad.ui.board.TRASHED_NOTE_TOP_BAR_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.editedLabel
import com.tracepad.ui.history.HISTORY_TAG
import com.tracepad.ui.history.timelineEntryTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** Reading a saved note without the keyboard, a note opened from Trash, and old versions in history. */
@RunWith(AndroidJUnit4::class)
class ReadingAndTrashedNoteScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun namesIn(barTag: String): List<String> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription) and hasAnyAncestor(hasTestTag(barTag)))
            .fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.x }
            .map { it.config[SemanticsProperties.ContentDescription].single() }

    private fun styleOf(matcher: SemanticsMatcher): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(matcher).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first().layoutInput.style
    }

    private fun assertDp(expected: Dp, actual: Dp, what: String) =
        assertTrue("$what: expected $expected, got $actual", abs((expected - actual).value) < 1f)

    private fun openTrashedNote(noteId: String) {
        // Trashed after start, on the real clock, so startup cleanup doesn't count it as 30 days old.
        app.start(compose)
        runBlocking { app.repository.moveToTrash(noteId, app.deviceId) }
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-trash").performClick()
        compose.waitForTag(noteCardTag(noteId))
        compose.onNodeWithTag(noteCardTag(noteId)).performClick()
        compose.waitForTag(TRASHED_NOTE_TAG)
        compose.waitForTag(READ_ONLY_NOTE_TAG)
    }

    private fun inTrash(text: String) = hasText(text) and hasAnyAncestor(hasTestTag(READ_ONLY_NOTE_TAG))

    private fun openMore() {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(TRASHED_NOTE_MORE_SHEET_TAG)
    }

    @Test
    fun aSavedNoteOpensUnfocusedAndATapPutsTheCursorThere() {
        app.note("n1", "Plans", "Milk")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(EDITOR_BODY_TAG)
        compose.waitForIdle()
        compose.onNodeWithTag(EDITOR_TITLE_TAG).assertIsNotFocused().assertIsDisplayed()
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertIsNotFocused()
        assertEquals(22.sp, styleOf(hasTestTag(EDITOR_TITLE_TAG)).fontSize)
        assertEquals(16.sp, styleOf(hasTestTag(EDITOR_BODY_TAG)).fontSize)
        // A tap past the end of the line puts the cursor at the end of the words.
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTouchInput { click(Offset(width - 2f, height / 2f)) }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag(EDITOR_BODY_TAG).assertIsFocused() }.isSuccess }
        val selection = compose.onNodeWithTag(EDITOR_BODY_TAG).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange("Milk".length), selection)
        // Nothing is written by a tap.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(noteCardTag("n1"))
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("n1") }.size)
    }

    @Test
    fun aTrashedNoteHasBackAndMoreOnlyAndCantBeEdited() {
        app.note("n1", "Old list", "Bread")
        runBlocking { app.repository.setColor("n1", "#f28b82") }
        openTrashedNote("n1")
        assertEquals(listOf("Back"), namesIn(TRASHED_NOTE_TOP_BAR_TAG))
        assertEquals(listOf("More options"), namesIn(TRASHED_NOTE_BOTTOM_BAR_TAG))
        for (gone in listOf("Pin note", "Archive", "Add", "Color", "Restore", "Delete forever")) {
            compose.onNodeWithContentDescription(gone).assertDoesNotExist()
        }
        assertDp(64.dp, compose.onNodeWithTag(TRASHED_NOTE_TOP_BAR_TAG).getBoundsInRoot().let { it.bottom - it.top }, "top bar")
        assertDp(56.dp, compose.onNodeWithTag(TRASHED_NOTE_BOTTOM_BAR_TAG).getBoundsInRoot().let { it.bottom - it.top }, "bottom bar")
        // No field takes typed text.
        assertEquals(0, compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).fetchSemanticsNodes().size)
        val title = styleOf(inTrash("Old list"))
        assertEquals(22.sp, title.fontSize)
        assertEquals(16.sp, styleOf(inTrash("Bread")).fontSize)
        compose.onNode(inTrash("Bread")).performClick()
        compose.waitUntil(5_000) { exists(hasText(CANT_EDIT_IN_TRASH)) }
        compose.onNodeWithText(CANT_EDIT_IN_TRASH).assertIsDisplayed()
        compose.onNodeWithText("Undo").assertDoesNotExist()
        // The note is still in the trash.
        assertNotNull(runBlocking { app.db.noteDao().getNote("n1")!!.trashedAt })
    }

    @Test
    fun moreShowsTheEditedLineRestoreAndDeleteForever() {
        app.note("n1", "Old list", "Bread")
        openTrashedNote("n1")
        openMore()
        val updated = runBlocking { app.db.noteDao().getNote("n1")!!.updatedAt }
        val is24Hour = DateFormat.is24HourFormat(ApplicationProvider.getApplicationContext())
        val expected = editedLabel(updated, Instant.now(), ZoneId.systemDefault(), is24Hour)
        val tops = listOf(expected, "Restore", "Delete forever").map {
            compose.onNodeWithText(it).assertIsDisplayed().getBoundsInRoot().top
        }
        assertEquals(tops.sortedBy { it.value }, tops)
    }

    @Test
    fun restorePutsTheNoteBackWithItsPinAndColor() {
        app.note("n1", "Old list", "Bread")
        runBlocking {
            app.repository.setPinned("n1", true, app.deviceId)
            app.repository.setColor("n1", "#fff475")
        }
        openTrashedNote("n1")
        openMore()
        compose.onNodeWithText("Restore").performClick()
        // Back in Trash, which is empty now.
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(TRASHED_NOTE_TAG) == 0 }
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(noteCardTag("n1")) == 0 }
        val note = runBlocking { app.db.noteDao().getNote("n1")!! }
        assertNull(note.trashedAt)
        assertTrue(note.isPinned)
        assertEquals("#fff475", note.color)
        val events = runBlocking { app.db.historyDao().getForNote("n1") }.map { it.type }
        assertTrue(HistoryEventType.RESTORED in events)
        assertEquals(1, runBlocking { app.repository.listBoard(BoardView.Notes, BoardSort.EDITED) }.size)
    }

    @Test
    fun deleteForeverAsksFirstThenRemovesTheNote() {
        app.note("n1", "Old list", "Bread")
        openTrashedNote("n1")
        openMore()
        compose.onNodeWithText("Delete forever").performClick()
        compose.waitUntil(5_000) { exists(hasText("Delete this note forever?")) }
        assertEquals(16.sp, styleOf(hasText("Delete this note forever?")).fontSize)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { !exists(hasText("Delete this note forever?")) }
        compose.onNodeWithTag(TRASHED_NOTE_TAG).assertIsDisplayed()
        assertNotNull(runBlocking { app.db.noteDao().getNote("n1") })

        openMore()
        compose.onNodeWithText("Delete forever").performClick()
        compose.waitUntil(5_000) { exists(hasText("Delete this note forever?")) }
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.noteDao().getNote("n1") } == null }
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(TRASHED_NOTE_TAG) == 0 }
        compose.waitUntil(5_000) { compose.cardOrder().isEmpty() }
        assertEquals(0, runBlocking { app.repository.listBoard(BoardView.Trash, BoardSort.EDITED) }.size)
        assertEquals(0, runBlocking { app.repository.searchBoard("Bread", true, null, BoardSort.EDITED) }.size)
    }

    @Test
    fun aTrashedChecklistShowsTickedItemsStruckThroughAtTheBottomAndLabelChips() {
        val items = listOf(ChecklistItem("i1", "Milk", 1.0), ChecklistItem("i2", "Eggs", 2.0))
        runBlocking {
            app.repository.commit("n1", app.deviceId, null, TextContent(null, null), ChecklistContent("Shop", items))
            app.repository.setChecklistTick("n1", "i1", true, app.deviceId)
            val work = app.repository.createLabel("Work")!!
            app.repository.addLabelToNote("n1", work.id, app.deviceId)
        }
        openTrashedNote("n1")
        val milkY = compose.onNodeWithTag(readOnlyItemTag("i1")).getBoundsInRoot().top
        val eggsY = compose.onNodeWithTag(readOnlyItemTag("i2")).getBoundsInRoot().top
        assertTrue("the ticked item sits below", milkY > eggsY)
        assertEquals(TextDecoration.LineThrough, styleOf(inTrash("Milk")).textDecoration)
        assertTrue(styleOf(inTrash("Eggs")).textDecoration != TextDecoration.LineThrough)
        // The boxes can't be ticked, and the chip can't be tapped.
        assertEquals(0, compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).fetchSemanticsNodes().size)
        val chip = hasText("Work") and hasAnyAncestor(hasTestTag(READ_ONLY_LABELS_TAG))
        compose.onNode(chip).assertIsDisplayed()
        assertEquals(0, compose.onAllNodes(chip and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().size)
        compose.onNode(chip).performClick()
        compose.waitUntil(5_000) { exists(hasText(CANT_EDIT_IN_TRASH)) }
    }

    @Test
    fun anOldChecklistVersionShowsItsItemsWithCheckboxIcons() {
        val items = listOf(ChecklistItem("i1", "Milk", 1.0), ChecklistItem("i2", "Eggs", 2.0))
        val v1 = runBlocking {
            app.repository.commit("n1", app.deviceId, null, TextContent(null, null), ChecklistContent("Shop", items))
            app.repository.getListedNote("n1")!!.version.id
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Version history").performClick()
        compose.waitForTag(HISTORY_TAG)
        compose.onNodeWithTag(timelineEntryTag(v1)).performClick()
        compose.waitForTag(READ_ONLY_NOTE_TAG)
        compose.onNodeWithText("Old version").assertIsDisplayed()
        for (id in listOf("i1", "i2")) {
            val box = compose.onNodeWithTag(readOnlyItemBoxTag(id)).assertIsDisplayed().getBoundsInRoot()
            assertDp(18.dp, box.right - box.left, "checkbox icon size")
        }
        val milkY = compose.onNodeWithTag(readOnlyItemTag("i1")).getBoundsInRoot().top
        val eggsY = compose.onNodeWithTag(readOnlyItemTag("i2")).getBoundsInRoot().top
        assertTrue("each item on its own line", eggsY > milkY)
        compose.onNodeWithText("Milk").assertIsDisplayed()
        // No joined "Milk\nEggs" text.
        assertTrue(!exists(SemanticsMatcher("joined text") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("\n") } == true
        }))
    }

    @Test
    fun anOldVersionUsesTheEditorsTypeAndSpacing() {
        val v1 = app.note("n1", "Plan", "first draft")
        app.edit("n1", "Plan", "second draft")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Version history").performClick()
        compose.waitForTag(HISTORY_TAG)
        compose.onNodeWithTag(timelineEntryTag(v1)).performClick()
        compose.waitForTag(READ_ONLY_TITLE_TAG)
        val title = styleOf(hasTestTag(READ_ONLY_TITLE_TAG))
        val body = styleOf(hasTestTag(READ_ONLY_BODY_TAG))
        assertEquals(22.sp, title.fontSize)
        assertEquals(FontWeight.Normal, title.fontWeight)
        assertEquals(16.sp, body.fontSize)
        assertEquals(24.sp, body.lineHeight)
        assertEquals(Color(0xFF202124), title.color)
        assertEquals(Color(0xFF202124), body.color)
        val note = compose.onNodeWithTag(READ_ONLY_NOTE_TAG).getBoundsInRoot()
        val t = compose.onNodeWithTag(READ_ONLY_TITLE_TAG).getBoundsInRoot()
        val b = compose.onNodeWithTag(READ_ONLY_BODY_TAG).getBoundsInRoot()
        assertDp(8.dp, t.top - note.top, "above the title")
        assertDp(4.dp, b.top - t.bottom, "title to body")
        assertDp(16.dp, t.left - note.left, "title start")
        assertDp(16.dp, note.right - b.right, "body end")
    }
}
