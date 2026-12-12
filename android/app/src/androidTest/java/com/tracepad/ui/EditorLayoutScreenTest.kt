package com.tracepad.ui

import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_ADD_SHEET_TAG
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_BOTTOM_BAR_TAG
import com.tracepad.ui.editor.EDITOR_LABELS_TAG
import com.tracepad.ui.editor.EDITOR_MORE_SHEET_TAG
import com.tracepad.ui.editor.EDITOR_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.EDITOR_TOP_BAR_TAG
import com.tracepad.ui.editor.LABEL_NAME_FIELD_TAG
import com.tracepad.ui.editor.LABEL_NOTE_SCREEN_TAG
import com.tracepad.ui.editor.SAVING_DOT_TAG
import com.tracepad.ui.editor.editedLabel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** Keep's note screen: Back, Pin, Remind me and Archive on top; Add, Color, the dot and More below; the More sheet. */
@RunWith(AndroidJUnit4::class)
class EditorLayoutScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun openNote(noteId: String) {
        compose.waitForTag(noteCardTag(noteId))
        compose.onNodeWithTag(noteCardTag(noteId)).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
    }

    /** The accessible names inside a bar, from start to end. */
    private fun namesIn(barTag: String): List<String> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription) and hasAnyAncestor(hasTestTag(barTag)))
            .fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.x }
            .map { it.config[SemanticsProperties.ContentDescription].single() }

    private fun bounds(node: SemanticsNodeInteraction): Rect = with(compose.density) {
        val b = node.getBoundsInRoot()
        Rect(b.left.toPx(), b.top.toPx(), b.right.toPx(), b.bottom.toPx())
    }

    private fun px(value: Dp) = with(compose.density) { value.toPx() }

    private fun assertDp(expected: Dp, actualPx: Float, what: String) =
        assertTrue("$what: expected $expected, got ${actualPx / compose.density.density}dp", abs(px(expected) - actualPx) < 1.5f)

    private fun styleOf(tag: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first().layoutInput.style
    }

    /** The system Back key, sent to the window in front: the sheet's, while a sheet is open. */
    private fun pressBack() {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    }

    private fun sheetClosed(tag: String) = compose.onAllNodesWithTagCount(tag) == 0

    @Test
    fun theTopBarHasBackPinRemindMeAndArchiveOnly() {
        app.note("n1", "Plans", "Body")
        app.start(compose)
        openNote("n1")
        assertEquals(listOf("Back", "Pin note", "Remind me", "Archive"), namesIn(EDITOR_TOP_BAR_TAG))
        for (gone in listOf("Version history", "Move to trash")) {
            compose.onNodeWithContentDescription(gone).assertDoesNotExist()
        }
        assertDp(64.dp, bounds(compose.onNodeWithTag(EDITOR_TOP_BAR_TAG)).height, "top bar height")

        val pin = bounds(compose.onNodeWithContentDescription("Pin note"))
        val remind = bounds(compose.onNodeWithContentDescription("Remind me"))
        val archive = bounds(compose.onNodeWithContentDescription("Archive"))
        val editor = bounds(compose.onNodeWithTag(EDITOR_TAG))
        assertDp(40.dp, pin.width, "pin width")
        assertDp(40.dp, pin.height, "pin height")
        assertDp(40.dp, archive.width, "archive width")
        assertDp(40.dp, remind.width, "remind me width")
        assertDp(8.dp, remind.left - pin.right, "pin to remind me")
        assertDp(8.dp, archive.left - remind.right, "remind me to archive")
        assertDp(8.dp, editor.right - archive.right, "archive to the edge")
    }

    @Test
    fun theTitleIs22spAndTheBody16spWithKeepsSpacing() {
        app.note("n1", "Plans", "Body")
        app.start(compose)
        openNote("n1")
        val title = styleOf(EDITOR_TITLE_TAG)
        val body = styleOf(EDITOR_BODY_TAG)
        assertEquals(22.sp, title.fontSize)
        assertEquals(28.sp, title.lineHeight)
        assertEquals(FontWeight.Normal, title.fontWeight)
        assertEquals(16.sp, body.fontSize)
        assertEquals(24.sp, body.lineHeight)
        assertEquals(Color(0xFF202124), title.color)
        assertEquals(Color(0xFF202124), body.color)

        val bar = bounds(compose.onNodeWithTag(EDITOR_TOP_BAR_TAG))
        val titleBox = bounds(compose.onNodeWithTag(EDITOR_TITLE_TAG))
        val bodyBox = bounds(compose.onNodeWithTag(EDITOR_BODY_TAG))
        val editor = bounds(compose.onNodeWithTag(EDITOR_TAG))
        assertDp(8.dp, titleBox.top - bar.bottom, "top bar to title")
        assertDp(4.dp, bodyBox.top - titleBox.bottom, "title to body")
        assertDp(16.dp, titleBox.left - editor.left, "title start")
        assertDp(16.dp, editor.right - bodyBox.right, "body end")
    }

    @Test
    fun theBottomBarHasAddColorTheDotAndMore() {
        app.note("n1", "Plans", "Body")
        app.start(compose)
        openNote("n1")
        // The seeded note isn't synced, so the dot shows as a ring.
        compose.waitUntil { exists(hasTestTag(SAVING_DOT_TAG)) }
        assertEquals(listOf("Add", "Color", "Not synced yet", "More options"), namesIn(EDITOR_BOTTOM_BAR_TAG))
        assertTrue(exists(hasTestTag(SAVING_DOT_TAG) and hasAnyAncestor(hasTestTag(EDITOR_BOTTOM_BAR_TAG))))

        val bar = bounds(compose.onNodeWithTag(EDITOR_BOTTOM_BAR_TAG))
        val editor = bounds(compose.onNodeWithTag(EDITOR_TAG))
        val add = bounds(compose.onNodeWithContentDescription("Add"))
        val color = bounds(compose.onNodeWithContentDescription("Color"))
        val more = bounds(compose.onNodeWithContentDescription("More options"))
        val dot = bounds(compose.onNodeWithTag(SAVING_DOT_TAG))
        assertDp(56.dp, bar.height, "bottom bar height")
        assertDp(40.dp, add.width, "add width")
        assertDp(40.dp, color.height, "color height")
        assertDp(8.dp, add.left - editor.left, "add from the edge")
        assertDp(8.dp, color.left - add.right, "add to color")
        assertDp(56.dp, more.width, "more width")
        assertDp(40.dp, more.height, "more height")
        assertDp(8.dp, editor.right - more.right, "more from the edge")
        // The dot is centered in the space between Color and More.
        assertDp(0.dp, (dot.left + dot.right) / 2 - (color.right + more.left) / 2, "dot centered")
    }

    @Test
    fun aColoredNoteFillsTheWholeScreen() {
        app.note("n1", "Red one", "Body")
        runBlocking { app.repository.setColor("n1", "#f28b82") }
        app.start(compose)
        openNote("n1")
        val image = compose.onNodeWithTag(EDITOR_TAG).captureToImage()
        val red = Color(0xFFF28B82).toArgb()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        // Behind the status bar, and behind the navigation bar.
        assertEquals(red, pixels[1 * image.width + image.width / 2])
        assertEquals(red, pixels[(image.height - 2) * image.width + image.width / 2])
    }

    @Test
    fun moreShowsTheEditedLineDeleteLabelsAndVersionHistory() {
        app.note("n1", "Plans", "Body")
        app.start(compose)
        openNote("n1")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(EDITOR_MORE_SHEET_TAG)
        val updated = runBlocking { app.db.noteDao().getNote("n1")!!.updatedAt }
        val is24Hour = DateFormat.is24HourFormat(ApplicationProvider.getApplicationContext())
        val expected = editedLabel(updated, Instant.now(), ZoneId.systemDefault(), is24Hour)
        assertTrue(expected.startsWith("Edited "))
        compose.onNodeWithText(expected).assertIsDisplayed()
        for (row in listOf("Delete", "Labels", "Version history")) compose.onNodeWithText(row).assertIsDisplayed()
        // The order: the date first, then Delete, Labels and Version history.
        val tops = listOf(expected, "Delete", "Labels", "Version history").map { bounds(compose.onNodeWithText(it)).top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun aNewEmptyNotesMoreHasNoEditedLineAndNoVersionHistory() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(EDITOR_MORE_SHEET_TAG)
        compose.onNodeWithText("Delete").assertIsDisplayed()
        compose.onNodeWithText("Labels").assertIsDisplayed()
        compose.onNodeWithText("Version history").assertDoesNotExist()
        assertTrue(!exists(SemanticsMatcher("an Edited line") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Edited ") } == true
        }))
    }

    @Test
    fun deletingANewEmptyNoteThrowsItAwayWithNoSnackbar() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(EDITOR_MORE_SHEET_TAG)
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(EDITOR_TAG) == 0 }
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        compose.onNodeWithText("Note moved to trash").assertDoesNotExist()
        assertEquals(0, runBlocking { app.db.noteDao().getAllNotes().size })
    }

    @Test
    fun deleteSendsTheNoteToTheTrashWithUndo() {
        app.note("n1", "Old list")
        app.start(compose)
        openNote("n1")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(EDITOR_MORE_SHEET_TAG)
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { exists(hasText("Undo")) }
        compose.onNodeWithText("Note moved to trash").assertIsDisplayed()
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        assertTrue(runBlocking { app.db.noteDao().getNote("n1")!!.trashedAt } != null)
    }

    @Test
    fun backWithASheetOpenClosesOnlyTheSheet() {
        app.note("n1", "Plans", "Body")
        app.start(compose)
        openNote("n1")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForTag(EDITOR_MORE_SHEET_TAG)
        pressBack()
        compose.waitUntil(5_000) { sheetClosed(EDITOR_MORE_SHEET_TAG) }
        compose.onNodeWithTag(EDITOR_TAG).assertIsDisplayed()

        compose.onNodeWithContentDescription("Add").performClick()
        compose.waitForTag(EDITOR_ADD_SHEET_TAG)
        compose.onNodeWithText("Show checkboxes").assertIsDisplayed()
        pressBack()
        compose.waitUntil(5_000) { sheetClosed(EDITOR_ADD_SHEET_TAG) }
        compose.onNodeWithTag(EDITOR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertIsDisplayed()
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("n1") }.size)
    }

    @Test
    fun tappingALabelChipOpensLabels() {
        app.note("n1", "Plans", "Body")
        runBlocking {
            val work = app.repository.createLabel("Work")!!
            app.repository.addLabelToNote("n1", work.id, app.deviceId)
        }
        app.start(compose)
        openNote("n1")
        compose.waitForTag(EDITOR_LABELS_TAG)
        compose.onNode(hasText("Work") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).performClick()
        compose.waitForTag(LABEL_NAME_FIELD_TAG)
        compose.onNodeWithTag(LABEL_NOTE_SCREEN_TAG).assertIsDisplayed()
    }
}
