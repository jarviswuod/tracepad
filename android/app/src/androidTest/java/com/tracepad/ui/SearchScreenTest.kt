package com.tracepad.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.CommitResult
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.INCLUDE_ARCHIVED_TAG
import com.tracepad.ui.board.SEARCH_FIELD_TAG
import com.tracepad.ui.board.archivedMarkTag
import com.tracepad.ui.board.noteCardTag
import kotlinx.coroutines.runBlocking
import org.junit.After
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

    @Test
    fun searchTheArchivedSwitchAndSearchInsideALabel() {
        seed()
        app.start(compose)
        compose.waitForTag(noteCardTag("pie"))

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
        compose.waitUntil { compose.onAllNodes(hasText("No notes match")).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextClearance()
        results(setOf("pie", "pear", "list"))

        // A label view starts with an empty box, and its search stays inside the label.
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-label-$labelId").performClick()
        results(setOf("list", "archived"))
        compose.onNodeWithTag(SEARCH_FIELD_TAG).performTextInput("apple")
        results(setOf("list"))
        compose.onNodeWithTag(INCLUDE_ARCHIVED_TAG).performClick()
        results(setOf("list", "archived"))
    }
}
