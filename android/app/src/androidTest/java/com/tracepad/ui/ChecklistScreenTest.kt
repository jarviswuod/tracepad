package com.tracepad.ui

import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.checklistItemTag
import com.tracepad.ui.editor.checklistTickTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChecklistScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun onlyNoteId(): String = runBlocking { app.db.noteDao().getAllNotes().single().id }

    private fun versions(noteId: String) = runBlocking { app.db.noteDao().getVersions(noteId) }

    @Test
    fun makeAChecklistTickAnItemAndSeeItInHistory() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithTag(EDITOR_TITLE_TAG).performTextInput("Shop")
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput("Milk\nEggs")

        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("Show checkboxes").performClick()
        compose.waitUntil { runCatching { onlyNoteId() }.isSuccess }
        val noteId = onlyNoteId()
        compose.waitUntil { versions(noteId).firstOrNull()?.kind == NoteKind.CHECKLIST }
        val items = versions(noteId).first().checklistItems!!
        assertEquals(listOf("Milk", "Eggs"), items.map { it.text })
        val (milk, eggs) = items

        // An item edit waits for leaving; a tick writes at once and cuts no version.
        compose.onNodeWithTag(checklistItemTag(eggs.id)).performTextReplacement("Free-range eggs")
        compose.onNodeWithContentDescription("Tick Milk").performClick()
        compose.waitUntil { runBlocking { app.repository.listTickedItemIds(noteId) } == setOf(milk.id) }
        compose.onNodeWithTag(checklistTickTag(milk.id)).assertIsOn()
        // Ticked items move to the bottom.
        val milkY = compose.onNodeWithTag(checklistItemTag(milk.id)).fetchSemanticsNode().positionInRoot.y
        val eggsY = compose.onNodeWithTag(checklistItemTag(eggs.id)).fetchSemanticsNode().positionInRoot.y
        assert(milkY > eggsY) { "the ticked item sits below the unticked one" }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Version history").performClick()
        compose.waitUntil { compose.onAllNodes(hasText("Ticked")).fetchSemanticsNodes().isNotEmpty() }
        // Leaving for history cut the item edit as a second version; the tick made none.
        assertEquals(2, versions(noteId).size)
        assertEquals(listOf("Milk", "Free-range eggs"), versions(noteId).first().checklistItems!!.map { it.text })
        assertEquals(
            listOf(HistoryEventType.TICKED),
            runBlocking { app.db.historyDao().getForNote(noteId) }.map { it.type },
        )
    }

    @Test
    fun hidingCheckboxesTurnsItemsBackIntoLines() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput("One\nTwo")
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("Show checkboxes").performClick()
        compose.waitUntil { runCatching { versions(onlyNoteId()).size == 1 }.getOrDefault(false) }
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("Hide checkboxes").performClick()
        val noteId = onlyNoteId()
        compose.waitUntil { versions(noteId).size == 2 }
        val latest = versions(noteId).first()
        assertEquals(NoteKind.TEXT, latest.kind)
        assertEquals("One\nTwo", latest.body)
        compose.waitForTag(EDITOR_BODY_TAG)
    }
}
