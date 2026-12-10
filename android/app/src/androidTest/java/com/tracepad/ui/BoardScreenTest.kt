package com.tracepad.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteLabelEntity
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
        compose.waitForTag(EDITOR_TAG)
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

        compose.onNodeWithContentDescription("Sort").performClick()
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
        compose.onNodeWithText("Take a note").assertIsDisplayed()

        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-notes").performClick()
        compose.waitForTag(noteCardTag("keep"))
        assertEquals(listOf("keep"), compose.cardOrder())
    }
}
