package com.tracepad.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.BoardView
import com.tracepad.domain.BoardSort
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.TRASHED_NOTE_TAG
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import com.tracepad.ui.editor.SAVING_DOT_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorScreenTest {
    @get:Rule
    val compose = createComposeRule()
    private val app = TestApp(draftDebounceMs = 1_000)

    @After
    fun close() = app.close()

    private fun versions(noteId: String) = runBlocking { app.db.noteDao().getVersions(noteId) }

    private fun onlyNoteId(): String = runBlocking { app.db.noteDao().getAllNotes().single().id }

    @Test
    fun createTypeSeeTheDotLeaveAndEdit() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TITLE_TAG)

        compose.onNodeWithTag(EDITOR_TITLE_TAG).performTextInput("Groceries")
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput("Milk")
        compose.onNodeWithContentDescription("Unsaved").assertIsDisplayed()
        // The draft saves after the pause. Nothing is synced yet, so the dot becomes a ring.
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTagCount(SAVING_DOT_TAG) == 1 &&
                runCatching { compose.onNodeWithContentDescription("Not synced yet").assertExists() }.isSuccess
        }

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil { compose.cardOrder().size == 1 }
        val noteId = onlyNoteId()
        compose.onNodeWithText("Groceries").assertIsDisplayed()
        assertEquals(1, versions(noteId).size)
        assertNull(runBlocking { app.db.noteDao().getDraft(noteId, app.deviceId) })

        compose.onNodeWithTag(noteCardTag(noteId)).performClick()
        compose.waitForTag(EDITOR_BODY_TAG)
        // The cursor starts at the front of an opened note; put it at the end, as a tap there would.
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInputSelection(TextRange("Milk".length))
        compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput(" and eggs")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil { versions(noteId).size == 2 }
        val (latest, first) = versions(noteId)
        assertEquals(first.id, latest.parentVersionId)
        compose.waitUntil { runCatching { compose.onNodeWithText("Milk and eggs").assertExists() }.isSuccess }
    }

    @Test
    fun anEmptyNewNoteIsThrownAway() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(com.tracepad.ui.board.BOARD_TAG)
        compose.onNodeWithText("Take a note").assertIsDisplayed()
        assertEquals(0, runBlocking { app.db.noteDao().getAllNotes().size })
    }

    @Test
    fun aLeftoverDraftBecomesAVersionAtStartup() {
        val v1 = app.note("n1", "Shopping", "Bread")
        runBlocking { app.repository.saveDraft("n1", app.deviceId, v1, TextContent("Shopping", "Bread and jam")) }
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithText("Bread and jam").assertIsDisplayed()
        val (recovered, first) = versions("n1")
        assertEquals(v1, first.id)
        assertEquals(v1, recovered.parentVersionId)
        assertNull(runBlocking { app.db.noteDao().getDraft("n1", app.deviceId) })
    }

    @Test
    fun trashUndoTrashRestoreAndDeleteForever() {
        app.note("n1", "Old list")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))

        // Trash from the editor, then Undo.
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Undo").assertExists() }.isSuccess }
        compose.onNodeWithText("Note moved to trash").assertIsDisplayed()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForTag(noteCardTag("n1"))
        assertNull(runBlocking { app.db.noteDao().getNote("n1")!!.trashedAt })

        // Trash again; it shows in Trash with 30 days left, opens read-only, and restores.
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(noteCardTag("n1")) == 0 }
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.onNodeWithTag("drawer-trash").performClick()
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithText("30 days left").assertIsDisplayed()
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(TRASHED_NOTE_TAG)
        compose.onNodeWithText("Old list").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Restore").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(noteCardTag("n1")) == 0 && compose.onAllNodesWithTagCount(TRASHED_NOTE_TAG) == 0 }
        assertNull(runBlocking { app.db.noteDao().getNote("n1")!!.trashedAt })

        // Trash once more and delete forever, which asks first.
        runBlocking { app.repository.moveToTrash("n1", app.deviceId) }
        compose.waitForTag(noteCardTag("n1"))
        compose.onNodeWithTag(noteCardTag("n1")).performClick()
        compose.waitForTag(TRASHED_NOTE_TAG)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete forever").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Delete this note forever?").assertExists() }.isSuccess }
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { runBlocking { app.db.noteDao().getNote("n1") } == null }
        assertEquals(emptyList<Any>(), versions("n1"))
        compose.waitUntil(5_000) { compose.cardOrder().isEmpty() }
        assertEquals(0, runBlocking { app.repository.listBoard(BoardView.Trash, BoardSort.EDITED).size })
    }

    @Test
    fun typingLandsEveryKeystrokeInOrderWhileDraftsSave() {
        app.start(compose)
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_BODY_TAG)
        val words = listOf("one ", "two ", "three ", "four ", "five")
        for (word in words) {
            compose.onNodeWithTag(EDITOR_BODY_TAG).performTextInput(word)
            // Longer than the draft pause, so a draft save runs between words.
            Thread.sleep(1_200)
            compose.waitForIdle()
        }
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertTextEquals("one two three four five")
    }
}
