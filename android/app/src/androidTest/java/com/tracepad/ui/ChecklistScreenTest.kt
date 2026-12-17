package com.tracepad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextDecoration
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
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
        compose.waitUntil(5_000) { runCatching { onlyNoteId() }.isSuccess }
        val noteId = onlyNoteId()
        compose.waitUntil(5_000) { versions(noteId).firstOrNull()?.kind == NoteKind.CHECKLIST }
        val items = versions(noteId).first().checklistItems!!
        assertEquals(listOf("Milk", "Eggs"), items.map { it.text })
        val (milk, eggs) = items

        // An item edit waits for leaving; a tick writes at once and cuts no version.
        compose.onNodeWithTag(checklistItemTag(eggs.id)).performTextReplacement("Free-range eggs")
        compose.onNodeWithContentDescription("Tick Milk").performClick()
        compose.waitUntil(5_000) { runBlocking { app.repository.listTickedItemIds(noteId) } == setOf(milk.id) }
        compose.onNodeWithTag(checklistTickTag(milk.id)).assertIsOn()
        // Ticked items move to the bottom.
        val milkY = compose.onNodeWithTag(checklistItemTag(milk.id)).fetchSemanticsNode().positionInRoot.y
        val eggsY = compose.onNodeWithTag(checklistItemTag(eggs.id)).fetchSemanticsNode().positionInRoot.y
        assert(milkY > eggsY) { "the ticked item sits below the unticked one" }

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Version history").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Ticked")).fetchSemanticsNodes().isNotEmpty() }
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
        compose.waitUntil(5_000) { runCatching { versions(onlyNoteId()).size == 1 }.getOrDefault(false) }
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("Hide checkboxes").performClick()
        val noteId = onlyNoteId()
        compose.waitUntil(5_000) { versions(noteId).size == 2 }
        val latest = versions(noteId).first()
        assertEquals(NoteKind.TEXT, latest.kind)
        assertEquals("One\nTwo", latest.body)
        compose.waitForTag(EDITOR_BODY_TAG)
    }

    /** Item ids from top to bottom. */
    private fun shownItemIds(): List<String> =
        compose.onAllNodes(SemanticsMatcher("is a checklist item") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("checklist-item-") == true
        }).fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.y }
            .map { it.config[SemanticsProperties.TestTag].removePrefix("checklist-item-") }

    private fun item(id: String) = compose.onNodeWithTag(checklistItemTag(id))

    private fun itemText(id: String): String = item(id).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun shownTexts(): List<String> = shownItemIds().map(::itemText)

    private fun focusedItemId(): String? = shownItemIds().singleOrNull {
        item(it).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    }

    private fun waitForFocusOn(id: String) = compose.waitUntil(5_000) { focusedItemId() == id }

    private fun exists(description: String) =
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(description)))
            .fetchSemanticsNodes().isNotEmpty()

    /** A new checklist from the create menu, with the cursor in its one empty item. */
    private fun newList(): String {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("List").performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        val first = shownItemIds().single()
        waitForFocusOn(first)
        return first
    }

    @Test
    fun onlyTheFocusedRowShowsItsButtonsAndEnterAddsTheNextItem() {
        val milk = newList()
        item(milk).performTextInput("Milk")
        assertTrue(exists("Move Milk up"))
        assertTrue(exists("Move Milk down"))
        assertTrue(exists("Remove Milk"))
        // Enter at the end: a new empty item right below, with the cursor in it.
        item(milk).performTextInput("\n")
        compose.waitUntil(5_000) { shownItemIds().size == 2 }
        val eggs = shownItemIds()[1]
        waitForFocusOn(eggs)
        assertEquals(listOf("Milk", ""), shownTexts())
        assertTrue(!exists("Move Milk up") && !exists("Move Milk down") && !exists("Remove Milk"))
        assertTrue(exists("Move item up") && exists("Remove item"))
        item(eggs).performTextInput("Eggs")
        // Enter in the middle splits the text: the part after the cursor becomes the next item.
        item(milk).performClick()
        waitForFocusOn(milk)
        item(milk).performTextInputSelection(TextRange(2))
        item(milk).performTextInput("\n")
        compose.waitUntil(5_000) { shownItemIds().size == 3 }
        assertEquals(listOf("Mi", "lk", "Eggs"), shownTexts())
        val lk = shownItemIds()[1]
        waitForFocusOn(lk)
        assertEquals(TextRange(0), item(lk).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertTrue(exists("Move lk up") && !exists("Move Mi up") && !exists("Move Eggs up"))
        // "List item" adds an empty item at the end of the unticked ones and focuses it.
        compose.onNodeWithText("List item").performClick()
        compose.waitUntil(5_000) { shownItemIds().size == 4 }
        waitForFocusOn(shownItemIds()[3])
        assertEquals(listOf("Mi", "lk", "Eggs", ""), shownTexts())
        // None of it is a version until leaving; leaving cuts exactly one.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { runCatching { versions(onlyNoteId()).size == 1 }.getOrDefault(false) }
        assertEquals(listOf("Mi", "lk", "Eggs", ""), versions(onlyNoteId()).single().checklistItems!!.sortedBy { it.position }.map { it.text })
    }

    @Test
    fun backspaceOnAnEmptyItemRemovesItAndFocusesTheEndOfTheOneAbove() {
        val first = newList()
        // On the first item Backspace does nothing.
        item(first).performKeyInput { pressKey(Key.Backspace) }
        assertEquals(1, shownItemIds().size)
        item(first).performTextInput("Milk")
        item(first).performTextInput("\n")
        compose.waitUntil(5_000) { shownItemIds().size == 2 }
        val empty = shownItemIds()[1]
        waitForFocusOn(empty)
        item(empty).performKeyInput { pressKey(Key.Backspace) }
        compose.waitUntil(5_000) { shownItemIds().size == 1 }
        waitForFocusOn(first)
        assertEquals(TextRange(4), item(first).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        assertEquals(listOf("Milk"), shownTexts())
    }

    @Test
    fun aTickedItemGoesUnderTheTickedLineWhichFoldsAwayAndBack() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput("Milk\nEggs")
        compose.onNodeWithContentDescription("Add").performClick()
        compose.onNodeWithText("Show checkboxes").performClick()
        compose.waitUntil(5_000) { runCatching { versions(onlyNoteId()).size == 1 }.getOrDefault(false) }
        val noteId = onlyNoteId()
        val (milk, eggs) = versions(noteId).single().checklistItems!!.sortedBy { it.position }
        assertEquals(0, compose.onAllNodes(hasText("ticked item", substring = true)).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Tick Milk").performClick()
        compose.waitUntil(5_000) { runBlocking { app.repository.listTickedItemIds(noteId) } == setOf(milk.id) }
        waitForText("1 ticked item")
        compose.onNodeWithTag(checklistTickTag(milk.id)).assertIsOn()
        val headerY = compose.onNodeWithText("1 ticked item").fetchSemanticsNode().positionInRoot.y
        assertTrue(item(eggs.id).fetchSemanticsNode().positionInRoot.y < headerY)
        assertTrue(item(milk.id).fetchSemanticsNode().positionInRoot.y > headerY)
        assertEquals(TextDecoration.LineThrough, textDecoration(milk.id))
        assertEquals(null, textDecoration(eggs.id))
        // A history entry and no version.
        assertEquals(1, versions(noteId).size)
        assertEquals(listOf(HistoryEventType.TICKED), runBlocking { app.db.historyDao().getForNote(noteId) }.map { it.type })
        // Folding hides the ticked items and shows them again, and writes nothing.
        compose.onNodeWithText("1 ticked item").performClick()
        compose.waitUntil(5_000) { shownItemIds() == listOf(eggs.id) }
        compose.onNodeWithText("1 ticked item").performClick()
        compose.waitUntil(5_000) { shownItemIds() == listOf(eggs.id, milk.id) }
        assertEquals(1, versions(noteId).size)
        assertEquals(1, runBlocking { app.db.historyDao().getForNote(noteId) }.size)
        // A second tick makes it plural.
        compose.onNodeWithContentDescription("Tick Eggs").performClick()
        waitForText("2 ticked items")
    }

    private fun textDecoration(id: String): TextDecoration? {
        val layouts = mutableListOf<TextLayoutResult>()
        item(id).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts).let { check(it) }
        return layouts.single().layoutInput.style.textDecoration
    }

    private fun waitForText(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
}
