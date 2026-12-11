package com.tracepad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_TAG
import com.tracepad.ui.history.COMPARE_NEWER_TAG
import com.tracepad.ui.history.COMPARE_OLDER_TAG
import com.tracepad.ui.history.HISTORY_TAG
import com.tracepad.ui.history.timelineEntryTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun openHistory(noteId: String) {
        compose.waitForTag(noteCardTag(noteId))
        compose.onNodeWithTag(noteCardTag(noteId)).performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Version history").performClick()
        compose.waitForTag(HISTORY_TAG)
    }

    @Test
    fun timelineNewestFirstWithEntriesThenAReadOnlyOldVersion() {
        val v1 = app.note("n1", "Plan", "first draft")
        val v2 = app.edit("n1", "Plan", "second draft")
        runBlocking { app.repository.setArchived("n1", true, app.deviceId) }
        runBlocking { app.repository.setArchived("n1", false, app.deviceId) }
        app.start(compose)
        openHistory("n1")

        compose.onNodeWithText("Plan: second draft").assertIsDisplayed()
        compose.onNodeWithText("Plan: first draft").assertIsDisplayed()
        compose.onNodeWithText("Unarchived").assertIsDisplayed()
        compose.onNodeWithText("Archived").assertIsDisplayed()
        val tops = listOf(v2, v1).map { id ->
            compose.onNodeWithTag(timelineEntryTag(id)).fetchSemanticsNode().positionInRoot.y
        }
        assertTrue("newest version above the older one", tops[0] < tops[1])

        compose.onNodeWithTag(timelineEntryTag(v1)).performClick()
        compose.onNodeWithText("Old version").assertIsDisplayed()
        compose.onNodeWithText("first draft").assertIsDisplayed()
        // Read-only: nothing on screen takes typed text.
        assertEquals(
            0,
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).fetchSemanticsNodes().size,
        )
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("History").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(noteCardTag("n1"))
    }

    @Test
    fun compareTwoVersionsSideBySide() {
        val v1 = app.note("n1", "Shopping", "buy milk and eggs")
        val v2 = app.edit("n1", "Shopping", "buy oat milk and bread")
        app.start(compose)
        openHistory("n1")

        compose.onNodeWithText("Compare").performClick()
        compose.onNodeWithText("Compare selected").assertIsNotEnabled()
        // Picked newest first; the older one still goes on the left.
        compose.onNodeWithTag(timelineEntryTag(v2)).performClick()
        compose.onNodeWithTag(timelineEntryTag(v1)).performClick()
        compose.onNodeWithText("Compare selected").assertIsEnabled().performClick()

        compose.onNode(hasText("buy milk and eggs") and hasAnyAncestor(hasTestTag(COMPARE_OLDER_TAG)))
            .assertIsDisplayed()
        compose.onNode(hasText("buy oat milk and bread") and hasAnyAncestor(hasTestTag(COMPARE_NEWER_TAG)))
            .assertIsDisplayed()
        compose.onNodeWithText("Older").assertIsDisplayed()
        compose.onNodeWithText("Newer").assertIsDisplayed()
    }
}
