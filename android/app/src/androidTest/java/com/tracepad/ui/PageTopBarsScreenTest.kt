package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.BoardView
import com.tracepad.domain.BoardSort
import com.tracepad.ui.board.BOARD_GRID_TAG
import com.tracepad.ui.board.HOME_SEARCH_BAR_TAG
import com.tracepad.ui.board.PAGE_TITLE_TAG
import com.tracepad.ui.board.PAGE_TOP_BAR_TAG
import com.tracepad.ui.board.SEARCH_FIELD_TAG
import com.tracepad.ui.board.SEARCH_SCREEN_TAG
import com.tracepad.ui.board.SORT_SHEET_TAG
import com.tracepad.ui.board.noteCardTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Keep's plain top bar on Reminders, a label, Archive and Trash, Trash's ⋮ menu, and each page's empty state. */
@RunWith(AndroidJUnit4::class)
class PageTopBarsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun onlyOne(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size == 1

    private fun inBar(description: String) =
        compose.onAllNodes(hasContentDescription(description) and hasAnyAncestor(hasTestTag(PAGE_TOP_BAR_TAG)))
            .fetchSemanticsNodes().isNotEmpty()

    private fun open(tag: String) {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag(tag)
        compose.onNodeWithTag(tag).performClick()
        // The closed drawer stays composed, so wait for it to leave the screen.
        compose.waitUntil(5_000) { !compose.onNodeWithTag("drawer-notes").isDisplayed() }
    }

    private fun titleStyle() = mutableListOf<TextLayoutResult>().also {
        compose.onNodeWithTag(PAGE_TITLE_TAG, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(it)
    }.single().layoutInput.style

    private fun assertTitle(name: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(PAGE_TITLE_TAG) and hasText(name), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(PAGE_TITLE_TAG, useUnmergedTree = true).assertTextEquals(name).assertIsDisplayed()
        val style = titleStyle()
        assertEquals(22.sp, style.fontSize)
        assertEquals(FontWeight.W400, style.fontWeight ?: FontWeight.W400)
        assertEquals(Color(0xFF202124), style.color)
        compose.onNodeWithTag(HOME_SEARCH_BAR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SEARCH_FIELD_TAG).assertDoesNotExist()
        assertTrue(inBar("Main menu"))
        assertTrue(inBar("List view"))
        assertTrue(inBar("Sort"))
    }

    @Test
    fun eachPageShowsItsNameAndItsOwnIcons() {
        app.note("n1", "Plans")
        val fruit = runBlocking { app.repository.createLabel("Fruit")!!.id }
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))

        open("drawer-reminders")
        assertTitle("Reminders")
        assertTrue(!inBar("Search") && !inBar("More options"))
        compose.onNodeWithContentDescription("Create note").assertIsDisplayed()

        open("drawer-label-$fruit")
        assertTitle("Fruit")
        assertTrue(inBar("Search") && !inBar("More options"))
        compose.onNodeWithContentDescription("Create note").assertIsDisplayed()

        open("drawer-archive")
        assertTitle("Archive")
        assertTrue(!inBar("Search") && !inBar("More options"))
        compose.onNodeWithContentDescription("Create note").assertDoesNotExist()
        // Sort opens the same sheet as on Notes; the old ⋮ sort dropdown is gone.
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.waitForTag(SORT_SHEET_TAG)
        compose.onNodeWithText("Sort by").assertIsDisplayed()
        compose.onNodeWithText("Newest created").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(SORT_SHEET_TAG) == 0 }

        open("drawer-trash")
        assertTitle("Trash")
        assertTrue(!inBar("Search") && inBar("More options"))
        compose.onNodeWithContentDescription("Create note").assertDoesNotExist()
        // The grid or list toggle works here too.
        compose.onNodeWithContentDescription("List view").performClick()
        assertTrue(inBar("Grid view"))
    }

    @Test
    fun aLabelPagesSearchFindsOnlyThatLabelsNotesAndBackReturnsToTheLabel() {
        app.note("pie", "Apple pie")
        app.note("tart", "Apple tart")
        val fruit = runBlocking {
            app.repository.createLabel("Fruit")!!.id.also { app.repository.addLabelToNote("tart", it, app.deviceId) }
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("pie"))
        open("drawer-label-$fruit")
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("tart") }
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForTag(SEARCH_SCREEN_TAG)
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("apple")
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("tart") }
        compose.onNodeWithTag(noteCardTag("pie")).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(SEARCH_SCREEN_TAG) == 0 }
        assertTitle("Fruit")
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("tart") }
    }

    @Test
    fun trashsMenuOffersEmptyTrashOnlyWithNotesAndAsksFirst() {
        app.note("a", "Alpha")
        app.note("b", "Bravo")
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        open("drawer-trash")
        compose.waitUntil(5_000) { exists("No notes in Trash") }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitForIdle()
        assertTrue(!exists("Empty trash"))

        runBlocking {
            app.repository.moveToTrash("a", app.deviceId)
            app.repository.moveToTrash("b", app.deviceId)
        }
        compose.waitUntil(5_000) { compose.cardOrder().toSet() == setOf("a", "b") }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitUntil(5_000) { exists("Empty trash") }
        compose.onNodeWithText("Empty trash").performClick()
        compose.waitUntil(5_000) { exists("All notes in Trash will be permanently deleted.") }
        assertTrue("no title", !exists("Empty trash?"))
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { !exists("All notes in Trash will be permanently deleted.") }
        assertEquals(2, runBlocking { app.repository.listBoard(BoardView.Trash, BoardSort.EDITED).size })
        assertEquals(setOf("a", "b"), compose.cardOrder().toSet())

        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitUntil(5_000) { exists("Empty trash") }
        compose.onNodeWithText("Empty trash").performClick()
        compose.waitUntil(5_000) { exists("All notes in Trash will be permanently deleted.") && onlyOne("Empty trash") }
        compose.onNodeWithText("Empty trash").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.noteDao().getNote("a") == null && app.db.noteDao().getNote("b") == null } }
        assertNull(runBlocking { app.db.noteDao().getNote("a") })
        compose.waitUntil(5_000) { exists("No notes in Trash") }
    }

    @Test
    fun eachEmptyPageShowsItsOwnText() {
        val fruit = runBlocking { app.repository.createLabel("Fruit")!!.id }
        app.start(compose)
        compose.waitUntil(5_000) { exists("Take a note") }
        open("drawer-reminders")
        compose.waitUntil(5_000) { exists("Notes with upcoming reminders appear here") }
        open("drawer-label-$fruit")
        compose.waitUntil(5_000) { exists("No notes with this label yet") }
        open("drawer-archive")
        compose.waitUntil(5_000) { exists("Your archived notes appear here") }
        open("drawer-trash")
        compose.waitUntil(5_000) { exists("No notes in Trash") }
        assertTrue(!exists("Take a note"))
        open("drawer-notes")
        compose.waitUntil(5_000) { exists("Take a note") }
    }

    @Test
    fun theBarTurnsGreyOnceTheBoardScrollsUnderIt() {
        repeat(30) {
            app.note("n$it", "Note $it", "line\n".repeat(6))
            runBlocking { app.repository.setArchived("n$it", true, app.deviceId) }
        }
        app.start(compose)
        open("drawer-archive")
        compose.waitForTag(noteCardTag("n29"))
        fun barPixel(): Color {
            val image = compose.onNodeWithTag(PAGE_TOP_BAR_TAG).captureToImage().toPixelMap()
            return image[image.width / 2, image.height - 3]
        }
        assertEquals(Color(0xFFFFFFFF), barPixel())
        compose.onNodeWithTag(BOARD_GRID_TAG).performTouchInput {
            swipeUp(startY = bottom - 20f, endY = top + 20f, durationMillis = 400)
        }
        compose.waitUntil(5_000) { barPixel() == Color(0xFFF1F3F4) }
        // The bar stays on screen while scrolled.
        compose.onNodeWithTag(PAGE_TITLE_TAG, useUnmergedTree = true).assertIsDisplayed()
    }
}
