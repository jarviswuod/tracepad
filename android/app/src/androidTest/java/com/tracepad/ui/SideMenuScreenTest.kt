package com.tracepad.ui

import android.view.KeyEvent

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.DRAWER_LOGO_MARK_TAG
import com.tracepad.ui.board.DRAWER_LOGO_TAG
import com.tracepad.ui.board.DRAWER_LOGO_WORDMARK_TAG
import com.tracepad.ui.board.NEW_LABEL_FIELD_TAG
import com.tracepad.ui.board.noteCardTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Keep's side menu: order, item size, selection, the Labels group, Settings, Back, and scrolling. */
@RunWith(AndroidJUnit4::class)
class SideMenuScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun openMenu() {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-notes")
        // The menu keeps its scroll position, so after scrolling down only the bottom may be on screen.
        compose.waitUntil(5_000) {
            compose.onNodeWithTag("drawer-notes").isDisplayed() || compose.onNodeWithTag("drawer-trash").isDisplayed()
        }
        compose.waitForIdle()
    }

    private fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    private fun seedLabels(vararg names: String) = runBlocking {
        names.map { app.repository.createLabel(it)!!.id }
    }

    @Test
    fun itemsComeInKeepsOrderAre56dpTallAndOnlyTheCurrentViewIsSelected() {
        app.note("n1", "Plans")
        val (home, work) = seedLabels("Home", "Work")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        openMenu()

        val order = listOf(
            "drawer-notes", "drawer-reminders", "drawer-labels", "drawer-label-$home", "drawer-label-$work",
            "drawer-create-label", "drawer-archive", "drawer-trash", "drawer-settings",
        )
        val tops = order.map { top(it) }
        assertEquals("menu order", tops.sorted(), tops)
        assertTrue("no two items share a row", tops.zipWithNext().all { (a, b) -> a < b })
        assertTrue(exists(hasText("Create new label")))
        assertFalse("the old Edit labels item is gone", exists(hasText("Edit labels")))

        for (tag in order - "drawer-labels") compose.onNodeWithTag(tag).assertHeightIsEqualTo(56.dp)

        compose.onNodeWithTag("drawer-notes").assertIsSelected()
        for (tag in order - "drawer-notes" - "drawer-labels") compose.onNodeWithTag(tag).assertIsNotSelected()

        // The pale amber pill on the current item, no fill on the rest. Sample the pill's far end, past the text.
        fun endPixel(tag: String): Color {
            val image = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
            return image[image.width - 24, image.height / 2]
        }
        assertEquals(Color(0xFFFDEBC8), endPixel("drawer-notes"))
        assertEquals(Color(0xFFFFFFFF), endPixel("drawer-archive"))

        compose.onNodeWithTag("drawer-label-$work").performClick()
        openMenu()
        compose.onNodeWithTag("drawer-label-$work").assertIsSelected()
        compose.onNodeWithTag("drawer-notes").assertIsNotSelected()
        compose.onNodeWithTag("drawer-label-$home").assertIsNotSelected()
    }

    @Test
    fun theHeaderIsTheLogoWithOneNameAboveNotes() {
        app.start(compose)
        openMenu()
        val logo = compose.onNodeWithTag(DRAWER_LOGO_TAG)
        logo.assertIsDisplayed()
        assertEquals(listOf("Tracepad"), logo.fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
        assertTrue("logo above Notes", top(DRAWER_LOGO_TAG) < top("drawer-notes"))
        // The images have no names of their own, and the old "Tracepad" text is gone.
        for (tag in listOf(DRAWER_LOGO_MARK_TAG, DRAWER_LOGO_WORDMARK_TAG)) {
            val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            assertFalse(tag, SemanticsProperties.ContentDescription in node.config)
        }
        assertFalse(exists(hasText("Tracepad")))
        compose.onNodeWithTag(DRAWER_LOGO_MARK_TAG, useUnmergedTree = true)
            .assertWidthIsEqualTo(32.dp).assertHeightIsEqualTo(32.dp)
            .assertLeftPositionInRootIsEqualTo(28.dp)
        compose.onNodeWithTag(DRAWER_LOGO_WORDMARK_TAG, useUnmergedTree = true)
            .assertHeightIsEqualTo(20.dp).assertWidthIsEqualTo(100.dp)
            .assertLeftPositionInRootIsEqualTo(72.dp)
        // 20dp above and below the 32dp mark.
        logo.assertHeightIsEqualTo(72.dp)
        val logoBounds = logo.fetchSemanticsNode().boundsInRoot
        val mark = compose.onNodeWithTag(DRAWER_LOGO_MARK_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertEquals(20f, (mark.top - logoBounds.top) / density, 0.5f)
        // The wordmark takes the text color (onSurface).
        val word = compose.onNodeWithTag(DRAWER_LOGO_WORDMARK_TAG, useUnmergedTree = true).captureToImage().toPixelMap()
        val colors = (0 until word.width).flatMap { x -> (0 until word.height).map { y -> word[x, y] } }.toSet()
        assertTrue("wordmark tinted onSurface", Color(0xFF14213D) in colors)
        assertFalse("wordmark not left black", Color.Black in colors)
    }
    @Test
    fun theLabelsGroupShowsWithNoLabels() {
        app.start(compose)
        openMenu()
        compose.onNodeWithTag("drawer-labels").assertIsDisplayed()
        compose.onNodeWithTag("drawer-edit-labels").assertIsDisplayed()
        compose.onNodeWithTag("drawer-create-label").assertIsDisplayed()
        assertTrue(top("drawer-labels") < top("drawer-create-label"))
        assertTrue(top("drawer-create-label") < top("drawer-archive"))
    }

    @Test
    fun editOpensEditLabelsAndCreateNewLabelFocusesTheField() {
        app.start(compose)
        openMenu()
        compose.onNodeWithTag("drawer-edit-labels").performClick()
        compose.waitForTag(NEW_LABEL_FIELD_TAG)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil { compose.onAllNodesWithTagCount(NEW_LABEL_FIELD_TAG) == 0 }

        openMenu()
        compose.onNodeWithTag("drawer-create-label").performClick()
        compose.waitForTag(NEW_LABEL_FIELD_TAG)
        compose.waitUntil {
            exists(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, NEW_LABEL_FIELD_TAG) and
                SemanticsMatcher.expectValue(SemanticsProperties.Focused, true))
        }
        compose.onNodeWithTag(NEW_LABEL_FIELD_TAG).assertIsFocused()
    }

    @Test
    fun backClosesOnlyTheMenu() {
        app.note("n1", "Plans")
        app.start(compose)
        compose.waitForTag(noteCardTag("n1"))
        openMenu()
        // A real system Back key, as the phone sends it.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000) { !compose.onNodeWithTag("drawer-notes").isDisplayed() }
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        compose.onNodeWithTag(noteCardTag("n1")).assertIsDisplayed()
    }

    @Test
    fun withTwentyLabelsTrashCanBeScrolledToAndOpened() {
        app.note("n1", "Plans")
        seedLabels(*Array(20) { "Label ${it + 1}" })
        app.start(compose)
        // Trash after start, on the real clock, so the note is inside its 30 days.
        runBlocking { app.repository.moveToTrash("n1", app.deviceId) }
        openMenu()
        compose.onNodeWithTag("drawer-trash").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("drawer-trash").performClick()
        compose.waitForTag(noteCardTag("n1"))
        assertEquals(listOf("n1"), compose.cardOrder())
        openMenu()
        compose.onNodeWithTag("drawer-trash").performScrollTo().assertIsSelected()
    }
}
