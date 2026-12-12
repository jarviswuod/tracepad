package com.tracepad.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.domain.NoteKind
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.CREATE_MENU_LIST_TAG
import com.tracepad.ui.board.CREATE_MENU_SCRIM_TAG
import com.tracepad.ui.board.CREATE_MENU_TEXT_TAG
import com.tracepad.ui.editor.EDITOR_BODY_TAG
import com.tracepad.ui.editor.EDITOR_TAG
import com.tracepad.ui.editor.EDITOR_TITLE_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Keep's create menu: "List" and "Text" above the button, which turns into an X. */
@RunWith(AndroidJUnit4::class)
class CreateMenuScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private val checklistItem = SemanticsMatcher("is a checklist item") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("checklist-item-") == true
    }

    private fun noteCount() = runBlocking { app.db.noteDao().getAllNotes().size }

    private fun openMenu() {
        compose.onNodeWithContentDescription("Create note").performClick()
        compose.waitForTag(CREATE_MENU_TEXT_TAG)
    }

    private fun assertMenuClosed() {
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(CREATE_MENU_TEXT_TAG) == 0 }
        compose.onNodeWithTag(CREATE_MENU_LIST_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Create note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close menu").assertDoesNotExist()
        compose.onNodeWithTag(EDITOR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        assertEquals(0, noteCount())
    }

    @Test
    fun theButtonOpensListAndTextAboveIt() {
        app.start(compose)
        val button = compose.onNodeWithContentDescription("Create note")
        button.assertWidthIsEqualTo(56.dp).assertHeightIsEqualTo(56.dp)
        val root = compose.onRoot().getBoundsInRoot()
        val closed = button.getBoundsInRoot()
        // 16dp from the end, and 16dp above the navigation bar, whose height depends on the device.
        val navBar = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!
            .getInsets(WindowInsetsCompat.Type.navigationBars())
        val density = compose.density.density
        assertEquals(16f + navBar.right / density, (root.right - closed.right).value, 0.5f)
        assertEquals(16f + navBar.bottom / density, (root.bottom - closed.bottom).value, 0.5f)

        openMenu()
        compose.onNodeWithContentDescription("Close menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Create note").assertDoesNotExist()
        compose.onNodeWithText("List").assertIsDisplayed()
        compose.onNodeWithText("Text").assertIsDisplayed()
        // Opening the menu makes no note.
        compose.onNodeWithTag(EDITOR_TAG).assertDoesNotExist()
        assertEquals(0, noteCount())

        compose.waitForIdle()
        val x = compose.onNodeWithContentDescription("Close menu").getBoundsInRoot()
        val list = compose.onNodeWithTag(CREATE_MENU_LIST_TAG).assertHeightIsEqualTo(56.dp).getBoundsInRoot()
        val text = compose.onNodeWithTag(CREATE_MENU_TEXT_TAG).assertHeightIsEqualTo(56.dp).getBoundsInRoot()
        // "List" on top, "Text" nearest the button, both right-aligned with it, 8dp apart.
        assertTrue(list.bottom <= text.top && text.bottom <= x.top)
        assertEquals(8f, (text.top - list.bottom).value, 0.5f)
        assertEquals(x.right.value, list.right.value, 0.5f)
        assertEquals(x.right.value, text.right.value, 0.5f)
    }

    @Test
    fun theXClosesTheMenuWithNoNote() {
        app.start(compose)
        openMenu()
        compose.onNodeWithContentDescription("Close menu").performClick()
        assertMenuClosed()
    }

    @Test
    fun backClosesTheMenuWithNoNote() {
        app.start(compose)
        openMenu()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertMenuClosed()
        assertTrue("Back closed only the menu", !compose.activity.isFinishing)
    }

    @Test
    fun aTapOutsideClosesTheMenuWithNoNote() {
        app.start(compose)
        openMenu()
        compose.onNodeWithTag(CREATE_MENU_SCRIM_TAG).performTouchInput { click(Offset(width / 4f, height / 4f)) }
        assertMenuClosed()
    }

    @Test
    fun textOpensANewNoteWithTheCursorInTheBody() {
        app.start(compose)
        openMenu()
        compose.onNodeWithText("Text").performClick()
        compose.waitForTag(EDITOR_BODY_TAG)
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag(EDITOR_BODY_TAG).assertIsFocused() }.isSuccess
        }
        compose.onNodeWithTag(EDITOR_TITLE_TAG).assertIsNotFocused()
        compose.onNode(checklistItem).assertDoesNotExist()
        assertEquals("nothing is written until there's text", 0, noteCount())
    }

    @Test
    fun listOpensANewChecklistWithItsOneItemFocused() {
        app.start(compose)
        openMenu()
        compose.onNodeWithText("List").performClick()
        compose.waitForTag(EDITOR_TAG)
        compose.waitUntil(5_000) { runCatching { compose.onNode(checklistItem).assertIsFocused() }.isSuccess }
        assertEquals(1, compose.onAllNodes(checklistItem).fetchSemanticsNodes().size)
        compose.onNodeWithTag(EDITOR_BODY_TAG).assertDoesNotExist()
        compose.onNodeWithTag(EDITOR_TITLE_TAG).assertIsNotFocused()
        assertEquals("starting as a checklist writes nothing", 0, noteCount())

        // Left empty, it makes no note.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(BOARD_TAG)
        compose.waitForIdle()
        assertEquals(0, noteCount())
    }

    @Test
    fun aTypedListItemBecomesTheFirstChecklistVersionOnLeaving() {
        app.start(compose)
        openMenu()
        compose.onNodeWithText("List").performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNode(checklistItem).assertIsFocused() }.isSuccess }
        compose.onNode(checklistItem).performTextInput("Milk")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(5_000) { noteCount() == 1 }
        val noteId = runBlocking { app.db.noteDao().getAllNotes().single().id }
        val version = runBlocking { app.db.noteDao().getVersions(noteId) }.single()
        assertEquals(NoteKind.CHECKLIST, version.kind)
        assertNull(version.parentVersionId)
        assertEquals(listOf("Milk"), version.checklistItems!!.map { it.text })
    }
}
