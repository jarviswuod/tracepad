package com.tracepad.ui

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tracepad.data.local.CommitResult
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.HOME_SEARCH_BAR_TAG
import com.tracepad.ui.board.INCLUDE_ARCHIVED_TAG
import com.tracepad.ui.board.SEARCH_FIELD_TAG
import com.tracepad.ui.board.SEARCH_SCREEN_TAG
import com.tracepad.ui.board.archivedMarkTag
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
class SearchScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private var labelId = ""

    private fun seed() = runBlocking {
        app.note("pie", "Apple pie")
        app.note("archived", "Apple archive")
        app.note("trashed", "Apple trash")
        app.note("pear", "Pear", "nothing here")
        app.now = app.now.plusSeconds(1)
        val list = app.repository.commit(
            "list", app.deviceId, null, TextContent(null, null),
            ChecklistContent("Shop", listOf(ChecklistItem("i1", "Green APPLE", 0.0))),
        )
        check(list is CommitResult.Cut)
        app.repository.setArchived("archived", true, app.deviceId)
        app.repository.moveToTrash("trashed", app.deviceId)
        labelId = app.repository.createLabel("Fruit")!!.id
        app.repository.addLabelToNote("list", labelId, app.deviceId)
        app.repository.addLabelToNote("archived", labelId, app.deviceId)
    }

    private fun results(expected: Set<String>) {
        compose.waitUntil(5_000) { compose.cardOrder().toSet() == expected }
    }

    private fun noMatch() {
        compose.waitUntil { compose.onAllNodes(hasText("No notes match")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.cardOrder().isEmpty())
    }

    private fun fieldText(): String =
        compose.onNodeWithTag(SEARCH_FIELD_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun openSearch() {
        compose.onNodeWithTag(HOME_SEARCH_BAR_TAG).performClick()
        compose.waitForTag(SEARCH_SCREEN_TAG)
    }

    private fun clickBack() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("Back").performClick()
    }

    @Test
    fun searchTheArchivedSwitchAndSearchInsideALabel() {
        seed()
        app.start(compose)
        compose.waitForTag(noteCardTag("pie"))
        openSearch()
        // Title and checklist items, case ignored. Archived and trashed notes are left out.
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("apple")
        results(setOf("pie", "list"))
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).performClick()
        results(setOf("pie", "list", "archived"))
        // The keyboard may cover the card, so the mark is checked in the tree rather than on screen.
        compose.onNodeWithTag(archivedMarkTag("archived"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(archivedMarkTag("pie"), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(archivedMarkTag("list"), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextReplacement("banana")
        noMatch()
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextClearance()
        // With nothing typed the search screen shows no notes.
        compose.waitUntil { compose.cardOrder().isEmpty() }
        // Back closes the search screen and shows the whole board again.
        clickBack()
        compose.waitForTag(BOARD_TAG)
        results(setOf("pie", "pear", "list"))

        // A label view opens search from its Search icon, starts with an empty box, and stays inside the label.
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-label-$labelId").performClick()
        results(setOf("list", "archived"))
        compose.onNodeWithTag(SEARCH_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Search").performClick()
        compose.waitForTag(SEARCH_SCREEN_TAG)
        assertEquals("", fieldText())
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("apple")
        results(setOf("list"))
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).performClick()
        results(setOf("list", "archived"))
    }

    @Test
    fun theSearchScreenOpensFocusedAndBackClearsIt() {
        seed()
        app.start(compose)
        compose.waitForTag(noteCardTag("pie"))
        // Results follow the board's grid or list setting.
        compose.onNodeWithContentDescription("List view").performClick()
        openSearch()
        compose.onNodeWithTag(SEARCH_FIELD_TAG).assertIsFocused()
        compose.onNodeWithText("Search your notes").assertIsDisplayed()
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).assertIsOff()
        compose.onNodeWithText("Include archived").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.onNodeWithTag(BOARD_TAG).assertDoesNotExist()
        assertTrue(compose.cardOrder().isEmpty())

        // Different capitals still match; no Pinned or Others headings.
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("aPpLe")
        results(setOf("pie", "list"))
        compose.onNodeWithText("PINNED").assertDoesNotExist()
        val xs = listOf("pie", "list").map { compose.onNodeWithTag(noteCardTag(it)).fetchSemanticsNode().positionInRoot.x }
        assertEquals(xs[0], xs[1])

        // A trashed note's words find nothing.
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextReplacement("trash")
        noMatch()
        // The archived note only shows with the switch on, marked "Archived".
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextReplacement("archive")
        noMatch()
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).performClick()
        results(setOf("archived"))
        compose.onNodeWithTag(archivedMarkTag("archived"), useUnmergedTree = true).assertExists()

        // Clear empties the words but keeps the screen open.
        compose.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", fieldText())
        compose.waitUntil { compose.cardOrder().isEmpty() }
        compose.onNodeWithTag(SEARCH_SCREEN_TAG).assertExists()

        // Opening a result and coming back keeps the words and the switch.
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("apple")
        results(setOf("pie", "list", "archived"))
        compose.onNodeWithTag(noteCardTag("pie")).performClick()
        compose.waitForTag(EDITOR_TAG)
        clickBack()
        compose.waitForTag(SEARCH_SCREEN_TAG)
        assertEquals("apple", fieldText())
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).assertIsOn()
        results(setOf("pie", "list", "archived"))

        // System Back closes it (after the keyboard, if one is showing), clearing the words and the switch.
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performImeAction()
        repeat(2) {
            if (compose.onAllNodesWithTagCount(SEARCH_SCREEN_TAG) > 0) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                compose.waitForIdle()
            }
        }
        compose.waitForTag(BOARD_TAG)
        results(setOf("pie", "pear", "list"))
        openSearch()
        assertEquals("", fieldText())
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).assertIsOff()
        assertTrue(compose.cardOrder().isEmpty())
    }
}
