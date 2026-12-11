package com.tracepad.ui

import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteLabelEntity
import com.tracepad.ui.board.BOARD_GRID_TAG
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.HOME_SEARCH_BAR_TAG
import com.tracepad.ui.board.SEARCH_FIELD_TAG
import com.tracepad.ui.board.SORT_SHEET_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val app = TestApp()

    @After
    fun close() = app.close()

    @Test
    fun emptyBoardShowsTakeANoteAndTheCreateButton() {
        app.start(compose)
        // The board tag shows before the first read finishes; wait for the empty state itself.
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Take a note")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Take a note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Create note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TAG)
    }

    @Test
    fun notesHasKeepsSearchBarAndNoTitle() {
        // A body keeps the card taller than the 48dp touch minimum, which would otherwise center it lower.
        app.note("a", "Alpha", "First line\nSecond line")
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        val bar = compose.onNodeWithTag(HOME_SEARCH_BAR_TAG)
        bar.assertIsDisplayed().assertHeightIsEqualTo(56.dp)
        compose.onNode(hasText("Search your notes") and hasAnyAncestor(hasTestTag(HOME_SEARCH_BAR_TAG)), useUnmergedTree = true)
            .assertIsDisplayed()
        val inBar = hasAnyAncestor(hasTestTag(HOME_SEARCH_BAR_TAG))
        compose.onNode(hasContentDescription("List view") and inBar).assertIsDisplayed()
        compose.onNode(hasContentDescription("Sort") and inBar).assertIsDisplayed()
        compose.onNode(hasContentDescription("Main menu") and inBar).assertDoesNotExist()
        compose.onNodeWithContentDescription("Main menu").assertIsDisplayed()
        compose.onNode(hasText("Tracepad") and hasAnyAncestor(hasTestTag(BOARD_TAG))).assertDoesNotExist()
        compose.onNodeWithText("Include archived").assertDoesNotExist()
        compose.onNodeWithTag(SEARCH_FIELD_TAG).assertDoesNotExist()
        // The board starts 8dp below the bar.
        val barBottom = bar.getBoundsInRoot().bottom
        val cardTop = compose.onNodeWithTag(noteCardTag("a")).getBoundsInRoot().top
        assertEquals(8f, (cardTop - barBottom).value, 0.5f)
    }

    @Test
    fun scrollingDownHidesTheBarAndAnyScrollUpBringsItBack() {
        repeat(30) { app.note("n$it", "Note $it", "line\n".repeat(6)) }
        app.start(compose)
        compose.waitForTag(noteCardTag("n29"))
        val bar = compose.onNodeWithTag(HOME_SEARCH_BAR_TAG)
        val grid = compose.onNodeWithTag(BOARD_GRID_TAG)
        grid.performTouchInput { swipeUp(startY = bottom - 20f, endY = top + 20f, durationMillis = 400) }
        compose.waitUntil(5_000) { !bar.isDisplayed() }
        // A short, slow scroll up, far from the top of the board, brings the whole row back.
        grid.performTouchInput { swipeDown(startY = centerY, endY = centerY + 300f, durationMillis = 800) }
        compose.waitUntil(5_000) { bar.isDisplayed() }
        compose.onNodeWithContentDescription("Main menu").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTagCount(noteCardTag("n29")) == 0 || !compose.onNodeWithTag(noteCardTag("n29")).isDisplayed())
    }

    @Test
    fun pinnedFirstBothSortsAndGridOrList() {
        app.note("a", "Alpha")
        app.note("b", "Bravo")
        app.note("c", "Charlie")
        app.edit("a", "Alpha edited", null)
        runBlocking {
            app.db.noteDao().upsertNote(app.db.noteDao().getNote("b")!!.copy(isPinned = true))
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("c"))

        // Grid is the default: two columns.
        compose.onNodeWithContentDescription("List view").performClick()
        compose.onNodeWithContentDescription("Grid view").assertIsDisplayed()
        compose.onNodeWithText("PINNED").assertIsDisplayed()
        compose.onNodeWithText("OTHERS").assertIsDisplayed()
        assertEquals(listOf("b", "a", "c"), compose.cardOrder())

        // Sort opens Keep's sheet with the current sort checked; choosing one closes it.
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.waitForTag(SORT_SHEET_TAG)
        compose.onNodeWithText("Sort by").assertIsDisplayed()
        compose.onNodeWithText("Recently edited").assertIsSelected()
        compose.onNodeWithText("Newest created").assertIsNotSelected()
        compose.onNodeWithText("Newest created").assertHeightIsEqualTo(56.dp)
        compose.onNodeWithText("Newest created").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(SORT_SHEET_TAG) == 0 }
        // Pinned stays first.
        compose.waitUntil { compose.cardOrder() == listOf("b", "c", "a") }
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.waitForTag(SORT_SHEET_TAG)
        compose.onNodeWithText("Newest created").assertIsSelected()
        compose.onNodeWithText("Recently edited").assertIsNotSelected()
        compose.onNodeWithText("Recently edited").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(SORT_SHEET_TAG) == 0 }
        compose.waitUntil { compose.cardOrder() == listOf("b", "a", "c") }
        compose.onNodeWithContentDescription("Sort").performClick()
        compose.waitForTag(SORT_SHEET_TAG)
        compose.onNodeWithText("Newest created").performClick()
        compose.waitUntil { compose.cardOrder() == listOf("b", "c", "a") }

        compose.onNodeWithContentDescription("Grid view").performClick()
        compose.onNodeWithContentDescription("List view").assertIsDisplayed()
        compose.waitForTag(noteCardTag("a"))
    }

    @Test
    fun theMenuOpensEveryViewAndSwipingArchives() {
        app.note("keep", "Keep me")
        app.note("swipe", "Swipe me")
        runBlocking {
            app.db.labelDao().upsertLabel(LabelEntity("L1", null, "Home", app.now))
            app.db.labelDao().upsertNoteLabel(NoteLabelEntity("keep", "L1", false, app.now))
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("swipe"))

        compose.onNodeWithTag(noteCardTag("swipe")).performTouchInput { swipeRight() }
        compose.waitUntil { compose.onAllNodesWithTagCount(noteCardTag("swipe")) == 0 }
        assertTrue(runBlocking { app.db.noteDao().getNote("swipe")!!.isArchived })

        compose.onNodeWithContentDescription("Main menu").performClick()
        for (tag in listOf("drawer-notes", "drawer-reminders", "drawer-labels", "drawer-archive", "drawer-trash")) {
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        compose.onNodeWithTag("drawer-archive").performClick()
        compose.waitForTag(noteCardTag("swipe"))
        assertEquals(listOf("swipe"), compose.cardOrder())

        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-label-L1").performClick()
        compose.waitForTag(noteCardTag("keep"))
        assertEquals(listOf("keep"), compose.cardOrder())

        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-trash").performClick()
        compose.waitUntil { compose.cardOrder().isEmpty() }
        compose.onNodeWithText("No notes in Trash").assertIsDisplayed()

        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-notes").performClick()
        compose.waitForTag(noteCardTag("keep"))
        assertEquals(listOf("keep"), compose.cardOrder())
    }
}
