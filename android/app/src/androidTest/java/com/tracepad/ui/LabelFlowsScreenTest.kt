package com.tracepad.ui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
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
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.NEW_LABEL_FIELD_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.board.renameLabelFieldTag
import com.tracepad.ui.editor.EDITOR_LABELS_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.LABEL_NAME_FIELD_TAG
import com.tracepad.ui.editor.labelOptionTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every label path end to end: the Edit labels page, the note's Label note screen, and label views. */
@RunWith(AndroidJUnit4::class)
class LabelFlowsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun labels() = runBlocking { app.repository.listLabels() }

    private fun labelId(name: String) = labels().single { it.name == name }.id

    private fun active(noteId: String) = runBlocking { app.repository.listActiveLabelIds(noteId) }

    /** The top bar title: board text that isn't a card (a card merges its chips into one node). */
    private fun titleShows(text: String, cardId: String) =
        exists(hasText(text) and hasAnyAncestor(hasTestTag(BOARD_TAG)) and !hasTestTag(noteCardTag(cardId)))

    private fun cardHasChip(noteId: String, name: String) = exists(hasTestTag(noteCardTag(noteId)) and hasText(name))

    private fun openDrawerItem(tag: String) {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag(tag)
        compose.onNodeWithTag(tag).performClick()
    }

    private fun openEditLabels() {
        openDrawerItem("drawer-edit-labels")
        compose.waitUntil { exists(hasText("Edit labels")) }
    }

    @Test
    fun editLabelsRefusesBlankAndTakenNamesAndARenameShowsEverywhere() {
        app.note("n1", "Plans")
        runBlocking {
            val work = app.repository.createLabel("Work")!!
            app.repository.createLabel("Home")
            app.repository.addLabelToNote("n1", work.id, app.deviceId)
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        val work = labelId("Work")

        // Grouping: the label view lists the labeled note under the label's name.
        openDrawerItem("drawer-label-$work")
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("n1") }
        compose.waitUntil { titleShows("Work", "n1") }

        openEditLabels()
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextInput("work")
        compose.onNodeWithContentDescription("Create label").performClick()
        compose.waitUntil { exists(hasText("That label already exists or is blank.")) }
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextReplacement("   ")
        compose.onNodeWithContentDescription("Create label").performClick()
        compose.waitUntil { exists(hasText("That label already exists or is blank.")) }
        assertEquals(2, labels().size)

        compose.onNodeWithTag(renameLabelFieldTag(work)).performTextReplacement("HOME")
        compose.onNodeWithContentDescription("Rename Work").performClick()
        compose.waitUntil { exists(hasText("That label already exists or is blank.")) }
        assertEquals("Work", runBlocking { app.db.labelDao().getLabel(work) }!!.name)

        compose.onNodeWithTag(renameLabelFieldTag(work)).performTextReplacement("Office")
        compose.onNodeWithContentDescription("Rename Work").performClick()
        compose.waitUntil { runBlocking { app.db.labelDao().getLabel(work) }!!.name == "Office" }
        compose.onNodeWithContentDescription("Back").performClick()

        // The open label view, the card chip and the side menu all show the new name.
        compose.waitUntil(5_000) { cardHasChip("n1", "Office") }
        compose.waitUntil { titleShows("Office", "n1") }
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-label-$work")
        compose.onNode(hasTestTag("drawer-label-$work") and hasText("Office")).assertIsDisplayed()
        // Renaming adds no history entry to the note.
        assertEquals(
            listOf(HistoryEventType.LABEL_ADDED),
            runBlocking { app.db.historyDao().getForNote("n1") }.map { it.type },
        )
    }

    @Test
    fun theNoteDialogFiltersCreatesAddsAndRemovesLabels() {
        app.note("n1", "Trip")
        runBlocking {
            app.repository.createLabel("Work")
            app.repository.createLabel("Home")
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        val work = labelId("Work")
        val home = labelId("Home")

        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Labels").performClick()
        compose.waitForTag(labelOptionTag(work))

        // Typing filters the list. A name that already exists (case ignored) offers no Create.
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).performTextInput("WOR")
        compose.waitUntil { !exists(hasTestTag(labelOptionTag(home))) }
        compose.onNodeWithTag(labelOptionTag(work)).assertIsDisplayed()
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).performTextReplacement("work")
        compose.waitUntil { exists(hasTestTag(labelOptionTag(work))) }
        assertEquals(false, exists(hasText("Create \"work\"")))

        // A new name is created and put on the note in one go.
        compose.onNodeWithTag(LABEL_NAME_FIELD_TAG).performTextReplacement("Travel")
        compose.onNodeWithText("Create \"Travel\"").performClick()
        compose.waitUntil(5_000) { labels().any { it.name == "Travel" } && active("n1").size == 1 }
        val travel = labelId("Travel")
        assertEquals(setOf(travel), active("n1"))

        // Tick a second label, then untick it.
        compose.waitForTag(labelOptionTag(home))
        compose.onNodeWithTag(labelOptionTag(home)).performClick()
        compose.waitUntil { active("n1") == setOf(travel, home) }
        compose.onNodeWithTag(labelOptionTag(home)).performClick()
        compose.waitUntil { active("n1") == setOf(travel) }
        compose.onNodeWithContentDescription("Back").performClick()

        compose.waitForTag(EDITOR_LABELS_TAG)
        compose.onNode(hasText("Travel") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).assertIsDisplayed()
        assertEquals(false, exists(hasText("Home") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))))
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { cardHasChip("n1", "Travel") }
        assertEquals(false, cardHasChip("n1", "Home"))

        assertEquals(
            listOf(HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_ADDED, HistoryEventType.LABEL_REMOVED),
            runBlocking { app.db.historyDao().getForNote("n1") }.reversed().map { it.type },
        )
        assertEquals("labels cut no version", 1, runBlocking { app.db.noteDao().getVersions("n1") }.size)
    }

    @Test
    fun aLabelViewGroupsItsNotesAndFollowsRemovalsAndDeletes() {
        app.note("plain", "Plain")
        app.note("tagged", "Tagged")
        app.note("archived", "Archived one")
        app.note("trashed", "Trashed one")
        app.note("untagged", "Untagged later")
        runBlocking {
            val work = app.repository.createLabel("Work")!!
            val zed = app.repository.createLabel("Zed")!!
            val alpha = app.repository.createLabel("alpha")!!
            for (note in listOf("tagged", "archived", "trashed", "untagged")) {
                app.repository.addLabelToNote(note, work.id, app.deviceId)
            }
            app.repository.addLabelToNote("tagged", zed.id, app.deviceId)
            app.repository.addLabelToNote("tagged", alpha.id, app.deviceId)
            app.repository.removeLabelFromNote("untagged", work.id, app.deviceId)
            app.repository.setArchived("archived", true, app.deviceId)
        }
        app.start(compose)
        compose.waitForTag(noteCardTag("tagged"))
        // Trashed after startup: the seed clock is in the past, so the 30-day cleanup would remove it.
        runBlocking { app.repository.moveToTrash("trashed", app.deviceId) }
        val work = labelId("Work")

        // The side menu lists labels by name, case ignored.
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-label-$work")
        val order = labels().map { it.name }
        assertEquals(listOf("alpha", "Work", "Zed"), order)
        compose.onNodeWithTag("drawer-label-$work").performClick()

        // Archived notes stay in the label view; trashed and removed ones don't.
        compose.waitUntil(5_000) { compose.cardOrder().toSet() == setOf("tagged", "archived") }
        // A card shows two chips by name, then "+N" for the rest.
        compose.onNode(hasTestTag(noteCardTag("tagged")) and hasText("alpha") and hasText("Work") and hasText("+1"))
            .assertExists()

        // Taking the label off a note in the label view drops it from the view.
        compose.onNodeWithTag(noteCardTag("tagged")).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Labels").performClick()
        compose.waitForTag(labelOptionTag(work))
        compose.onNodeWithTag(labelOptionTag(work)).performClick()
        compose.waitUntil { work !in active("tagged") }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("archived") }

        // Restoring a trashed note brings it back into the label view with its label.
        runBlocking { app.repository.restoreFromTrash("trashed", app.deviceId) }
        compose.waitUntil(5_000) { compose.cardOrder().toSet() == setOf("archived", "trashed") }

        // Deleting the label being viewed goes back to Notes. Every note stays.
        openEditLabels()
        // The trash can shows while the row's name has focus.
        compose.onNodeWithTag(renameLabelFieldTag(work)).performClick()
        compose.onNodeWithContentDescription("Delete Work").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil { labels().none { it.id == work } }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { compose.cardOrder().toSet() == setOf("plain", "tagged", "trashed", "untagged") }
        assertEquals(false, exists(hasText("Work")))
        assertEquals(5, runBlocking { app.db.noteDao().getAllNotes() }.size)
        assertEquals(0, runBlocking { app.db.labelDao().getNoteLabelsForLabel(work) }.size)
    }
}
