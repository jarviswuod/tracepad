package com.tracepad.ui

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tracepad.domain.HistoryEventType
import com.tracepad.ui.board.EDIT_LABELS_SCREEN_TAG
import com.tracepad.ui.board.NEW_LABEL_FIELD_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.board.renameLabelFieldTag
import com.tracepad.ui.editor.COLOR_SWATCHES_TAG
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_COLOR_SHEET_TAG
import com.tracepad.ui.editor.EDITOR_LABELS_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.LABEL_NAME_FIELD_TAG
import com.tracepad.ui.editor.LABEL_NOTE_SCREEN_TAG
import com.tracepad.ui.editor.colorSwatchTag
import com.tracepad.ui.editor.labelOptionTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Task 33.8: the Color sheet, the Label note screen, and the Edit labels page. */
@RunWith(AndroidJUnit4::class)
class ColorAndLabelScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun labels() = runBlocking { app.repository.listLabels() }

    private fun labelId(name: String) = labels().single { it.name == name }.id

    private fun active(noteId: String) = runBlocking { app.repository.listActiveLabelIds(noteId) }

    private fun history(noteId: String) = runBlocking { app.db.historyDao().getForNote(noteId) }.map { it.type }

    private fun systemBack() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

    private fun openNote(noteId: String) {
        compose.waitForTag(noteCardTag(noteId))
        compose.onNodeWithTag(noteCardTag(noteId)).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
    }

    private fun openLabelNote() {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Labels").performClick()
        compose.waitForTag(LABEL_NOTE_SCREEN_TAG)
    }

    private fun top(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    private fun errorTop() = compose.onNodeWithText(REFUSED).getUnclippedBoundsInRoot().top

    @Test
    fun colorIsASheetOfRoundSwatchesThatStaysOpenAfterAPick() {
        app.note("a", "Alpha")
        app.start(compose)
        openNote("a")

        compose.onNodeWithContentDescription("Color").performClick()
        compose.waitForTag(EDITOR_COLOR_SHEET_TAG)
        compose.onNodeWithText("Color").assertIsDisplayed()

        // One 48dp swatch per color, in NOTE_COLORS order, each named by its color. Default starts selected.
        val lefts = NOTE_COLORS.map { color ->
            compose.onNodeWithTag(colorSwatchTag(color.name))
                .assertWidthIsEqualTo(48.dp)
                .assertHeightIsEqualTo(48.dp)
            compose.onNode(hasContentDescription(color.name) and hasAnyAncestor(hasTestTag(COLOR_SWATCHES_TAG)))
                .assertExists()
            compose.onNodeWithTag(colorSwatchTag(color.name)).getUnclippedBoundsInRoot().left
        }
        assertEquals(lefts.sorted(), lefts)
        compose.onNodeWithTag(colorSwatchTag("Default")).assertIsSelected()
        compose.onNodeWithTag(colorSwatchTag("Red")).assertIsNotSelected()

        compose.onNodeWithContentDescription("Red").performClick()
        compose.waitUntil { runBlocking { app.db.noteDao().getNote("a")!!.color } == "#f28b82" }
        compose.onNodeWithTag(EDITOR_COLOR_SHEET_TAG).assertExists()
        compose.onNodeWithTag(colorSwatchTag("Red")).assertIsSelected()
        compose.onNodeWithTag(colorSwatchTag("Default")).assertIsNotSelected()

        // Back closes only the sheet; the note stays open.
        systemBack()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(EDITOR_COLOR_SHEET_TAG) == 0 }
        compose.onNodeWithTag(EDITOR_TITLE_TAG).assertIsDisplayed()
        assertEquals("color adds no history entry", emptyList<HistoryEventType>(), history("a"))
    }

    @Test
    fun labelNoteFiltersTicksCreatesAndBackKeepsTheDraft() {
        app.note("n1", "Trip")
        runBlocking {
            app.repository.createLabel("Work")
            app.repository.createLabel("Personal")
        }
        app.start(compose)
        val work = labelId("Work")
        val personal = labelId("Personal")
        openNote("n1")
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput("Pack the tent")

        openLabelNote()
        // A full screen over the note, with the keyboard down.
        assertEquals(0, compose.onAllNodesWithTagCount(EDITOR_TITLE_TAG))
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).assertIsNotFocused()
        compose.onNodeWithTag(labelOptionTag(work)).assertHeightIsEqualTo(56.dp).assertIsOff()
        // The shared label order: by name, case ignored.
        assertTrue(top(labelOptionTag(personal)) < top(labelOptionTag(work)))

        // Typing filters, case ignored.
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).performTextInput("WOR")
        compose.waitUntil { !exists(hasTestTag(labelOptionTag(personal))) }
        compose.onNodeWithTag(labelOptionTag(work)).assertIsDisplayed()

        // Tapping the row ticks it at once, with a "label added" entry.
        compose.onNodeWithTag(labelOptionTag(work)).performClick()
        compose.waitUntil { active("n1") == setOf(work) }
        compose.onNodeWithTag(labelOptionTag(work)).assertIsOn()
        assertEquals(listOf(HistoryEventType.LABEL_ADDED), history("n1"))

        // A name that matches no label offers Create first; it makes the label and ticks it.
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).performTextReplacement("Home")
        compose.onNodeWithText("Create \"Home\"").assertIsDisplayed()
        compose.onNodeWithText("Create \"Home\"").performClick()
        compose.waitUntil(5_000) { labels().any { it.name == "Home" } && active("n1").size == 2 }
        val home = labelId("Home")
        compose.waitForTag(labelOptionTag(home))
        compose.onNodeWithTag(labelOptionTag(home)).assertIsOn()

        // The arrow returns to the note, its typed words still there and no version cut yet.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(EDITOR_BODY_TAG)
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertTextEquals("Pack the tent")
        compose.onNode(hasText("Work") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).assertIsDisplayed()
        compose.onNode(hasText("Home") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).assertIsDisplayed()
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("n1") }.size)

        // A chip opens the same screen; untick there, then system Back returns.
        compose.onNode(hasText("Work") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).performClick()
        compose.waitForTag(LABEL_NOTE_SCREEN_TAG)
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).assertIsNotFocused()
        compose.onNodeWithTag(labelOptionTag(work)).performClick()
        compose.waitUntil { active("n1") == setOf(home) }
        systemBack()
        compose.waitForTag(EDITOR_BODY_TAG)
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertTextEquals("Pack the tent")
        assertFalse(exists(hasText("Work") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))))
        assertEquals(
            listOf(HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_REMOVED),
            history("n1").reversed(),
        )
    }

    @Test
    fun editLabelsCreatesRenamesAndDeletesOnItsOwnPage() {
        app.note("n1", "Plans")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-edit-labels")
        compose.onNodeWithTag("drawer-edit-labels").performClick()
        compose.waitForTag(EDIT_LABELS_SCREEN_TAG)
        compose.onNodeWithText("Edit labels").assertIsDisplayed()
        // Opened from "Edit", the field waits for a tap.
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).assertIsNotFocused()
        compose.onNodeWithContentDescription("Cancel").assertDoesNotExist()

        // Create with the check, and with the keyboard's Done.
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextInput("Work")
        compose.onNodeWithContentDescription("Cancel").assertExists()
        compose.onNodeWithContentDescription("Create label").performClick()
        compose.waitUntil { labels().map { it.name } == listOf("Work") }
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextInput("Home")
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performImeAction()
        compose.waitUntil { labels().map { it.name } == listOf("Home", "Work") }
        val work = labelId("Work")
        val home = labelId("Home")
        compose.waitForTag(renameLabelFieldTag(work))
        compose.onNodeWithTag(renameLabelFieldTag(home)).assertTextEquals("Home")
        assertTrue("shared order", top(renameLabelFieldTag(home)) < top(renameLabelFieldTag(work)))

        // A taken name is refused, with the error under the create row.
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextInput("work")
        compose.onNodeWithContentDescription("Create label").performClick()
        compose.waitUntil { exists(hasText(REFUSED)) }
        assertTrue(errorTop() > top(NEW_LABEL_FIELD_TAG))
        assertTrue(errorTop() < top(renameLabelFieldTag(home)))
        assertEquals(2, labels().size)

        // X clears the field and drops its focus.
        compose.onNodeWithContentDescription("Cancel").performClick()
        // The typed text only; the node's Text also holds the placeholder.
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
            .assertIsNotFocused()
        compose.onNodeWithContentDescription("Cancel").assertDoesNotExist()

        // A row's trash can and check show only while its name has focus.
        compose.onNodeWithContentDescription("Delete Work").assertDoesNotExist()
        compose.onNodeWithContentDescription("Rename Work").assertDoesNotExist()
        compose.onNodeWithTag(renameLabelFieldTag(work)).performClick()
        compose.onNodeWithTag(renameLabelFieldTag(work)).assertIsFocused()
        compose.onNodeWithContentDescription("Delete Work").assertExists()

        // Renaming to a taken name shows the error under that row.
        compose.onNodeWithTag(renameLabelFieldTag(work)).performTextReplacement("HOME")
        compose.onNodeWithContentDescription("Rename Work").performClick()
        compose.waitUntil { exists(hasText(REFUSED)) }
        assertTrue(errorTop() > top(renameLabelFieldTag(work)))
        assertEquals("Work", runBlocking { app.db.labelDao().getLabel(work) }!!.name)

        compose.onNodeWithTag(renameLabelFieldTag(work)).performTextReplacement("Office")
        assertFalse("typing clears the error", exists(hasText(REFUSED)))
        compose.onNodeWithContentDescription("Rename Work").performClick()
        compose.waitUntil { runBlocking { app.db.labelDao().getLabel(work) }!!.name == "Office" }

        // Deleting asks first; Cancel keeps the label.
        compose.onNodeWithTag(renameLabelFieldTag(home)).performClick()
        compose.onNodeWithContentDescription("Delete Home").performClick()
        compose.onNodeWithText("Delete label?").assertIsDisplayed()
        compose.onNodeWithText("\"Home\" will be removed from every note. The notes stay.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(labels().any { it.id == home })
        compose.onNodeWithTag(renameLabelFieldTag(home)).performClick()
        compose.onNodeWithContentDescription("Delete Home").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil { labels().map { it.name } == listOf("Office") }

        // Back returns to the board with the side menu shut.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(noteCardTag("n1"))
        compose.waitForIdle()
        assertFalse(compose.onNodeWithTag("drawer-notes").isDisplayed())
    }

    @Test
    fun deletingTheViewedLabelSendsTheBoardToNotes() {
        app.note("n1", "Plans")
        runBlocking { app.repository.addLabelToNote("n1", app.repository.createLabel("Work")!!.id, app.deviceId) }
        app.start(compose)
        val work = labelId("Work")
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-label-$work")
        compose.onNodeWithTag("drawer-label-$work").performClick()
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("n1") }

        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-edit-labels")
        compose.onNodeWithTag("drawer-edit-labels").performClick()
        compose.waitForTag(renameLabelFieldTag(work))
        compose.onNodeWithTag(renameLabelFieldTag(work)).performClick()
        compose.onNodeWithContentDescription("Delete Work").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil { labels().isEmpty() }
        compose.onNodeWithContentDescription("Back").performClick()

        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-notes")
        compose.onNodeWithTag("drawer-notes").assertIsSelected()
    }

    private companion object {
        const val REFUSED = "That label already exists or is blank."
    }
}
