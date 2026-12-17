package com.tracepad.ui

import android.view.KeyEvent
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
import androidx.test.platform.app.InstrumentationRegistry
import com.tracepad.domain.HistoryEventType
import com.tracepad.ui.board.NEW_LABEL_FIELD_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.board.renameLabelFieldTag
import com.tracepad.ui.editor.EDITOR_COLOR_SHEET_TAG
import com.tracepad.ui.editor.EDITOR_LABELS_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.labelOptionTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LabelsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun labels() = runBlocking { app.repository.listLabels() }

    private fun exists(matcher: androidx.compose.ui.test.SemanticsMatcher) =
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun openEditLabels() {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-edit-labels").performClick()
        compose.waitUntil { exists(hasText("Edit labels")) }
    }

    @Test
    fun createRenameAddToANoteAndDeleteALabel() {
        app.note("n1", "Plans")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))

        openEditLabels()
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).performTextInput("Work")
        compose.onNodeWithContentDescription("Create label").performClick()
        compose.waitUntil { labels().size == 1 }
        val id = labels().single().id
        compose.waitForTag(renameLabelFieldTag(id))
        compose.onNodeWithTag(renameLabelFieldTag(id)).performTextReplacement("Office")
        compose.onNodeWithContentDescription("Rename Work").performClick()
        compose.waitUntil { labels().single().name == "Office" }
        compose.onNodeWithContentDescription("Back").performClick()

        // Put the label on the note from the editor.
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Labels").performClick()
        compose.waitForTag(labelOptionTag(id))
        compose.onNodeWithTag(labelOptionTag(id)).performClick()
        compose.waitUntil { runBlocking { app.repository.listActiveLabelIds("n1") } == setOf(id) }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(EDITOR_LABELS_TAG)
        compose.onNode(hasText("Office") and hasAnyAncestor(hasTestTag(EDITOR_LABELS_TAG))).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        // A clickable card merges its chips' text into the card node.
        compose.waitUntil(5_000) { exists(hasTestTag(noteCardTag("n1")) and hasText("Office")) }

        openEditLabels()
        // The trash can shows while the row's name has focus.
        compose.onNodeWithTag(renameLabelFieldTag(id)).performClick()
        compose.onNodeWithContentDescription("Delete Office").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil { labels().isEmpty() }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { !exists(hasTestTag(noteCardTag("n1")) and hasText("Office")) }
        compose.onNodeWithTag(noteCardTag("n1")).assertIsDisplayed()

        val history = runBlocking { app.db.historyDao().getForNote("n1") }.map { it.type }
        assertEquals(listOf(HistoryEventType.LABEL_REMOVED, HistoryEventType.LABEL_ADDED), history)
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("n1") }.size)
    }

    @Test
    fun pinColorAndArchiveFromTheEditor() {
        app.note("a", "Alpha")
        app.note("b", "Bravo")
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))

        compose.onNodeWithTag(noteCardTag("a")).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithContentDescription("Pin note").performClick()
        compose.waitUntil { exists(androidx.compose.ui.test.hasContentDescription("Unpin note")) }
        compose.onNodeWithContentDescription("Color").performClick()
        compose.onNodeWithContentDescription("Red").performClick()
        compose.waitUntil { runBlocking { app.db.noteDao().getNote("a")!!.color } == "#f28b82" }
        // The sheet stays open after a pick; system Back closes it.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(EDITOR_COLOR_SHEET_TAG) == 0 }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("a", "b") }
        compose.onNodeWithText("PINNED").assertIsDisplayed()

        compose.onNodeWithTag(noteCardTag("b")).performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)
        compose.onNodeWithContentDescription("Archive").performClick()
        compose.waitUntil(5_000) { compose.cardOrder() == listOf("a") }
        assertTrue(runBlocking { app.db.noteDao().getNote("b")!!.isArchived })

        val history = runBlocking { app.db.historyDao().getForNote("a") }.map { it.type }
        assertEquals("color adds no entry", listOf(HistoryEventType.PINNED), history)
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("a") }.size)
        assertEquals(1, runBlocking { app.db.noteDao().getVersions("b") }.size)
    }
}
