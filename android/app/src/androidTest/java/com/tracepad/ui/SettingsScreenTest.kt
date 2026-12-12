package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.ThemeChoice
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.settings.SETTINGS_SCREEN_TAG
import com.tracepad.ui.settings.SETTINGS_THEME_TAG
import com.tracepad.ui.settings.THEME_DIALOG_TAG
import com.tracepad.ui.settings.themeOptionTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Settings, then Theme, on the emulator: the dialog, Dark applied at once, Cancel, and Back. */
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun has(tag: String, text: String) =
        compose.onAllNodes(hasTestTag(tag) and hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun near(a: Color, b: Color) =
        abs(a.red - b.red) < 0.02f && abs(a.green - b.green) < 0.02f && abs(a.blue - b.blue) < 0.02f

    private fun pageColor(): Color {
        val pixels = compose.onNodeWithTag(SETTINGS_SCREEN_TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height * 3 / 4]
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitForTag("drawer-settings")
        compose.onNodeWithTag("drawer-settings").performScrollTo().assertIsNotSelected().performClick()
        compose.waitForTag(SETTINGS_SCREEN_TAG)
        compose.waitForIdle()
    }

    private fun openDialog() {
        compose.onNodeWithTag(SETTINGS_THEME_TAG).performClick()
        compose.waitForTag(THEME_DIALOG_TAG)
    }

    @Test
    fun darkAppliesAtOnceAndCancelChangesNothing() {
        app.start(compose)
        openSettings()
        assertTrue(has(SETTINGS_THEME_TAG, "System default"))
        openDialog()
        val order = listOf(ThemeChoice.LIGHT, ThemeChoice.DARK, ThemeChoice.SYSTEM)
        val tops = order.map { compose.onNodeWithTag(themeOptionTag(it)).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.SYSTEM)).assertIsSelected()
        val before = pageColor()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(THEME_DIALOG_TAG) == 0 }
        compose.waitForIdle()
        assertTrue(has(SETTINGS_THEME_TAG, "System default"))
        assertEquals("Cancel changes nothing", before, pageColor())

        // Whatever the phone's mode, Light and then Dark each apply at once.
        choose(ThemeChoice.LIGHT, "Light")
        assertTrue(near(pageColor(), Color(0xFFFFFFFF)))
        choose(ThemeChoice.DARK, "Dark")
        assertTrue(near(pageColor(), Color(0xFF080D18)))
    }

    private fun choose(choice: ThemeChoice, label: String) {
        openDialog()
        compose.onNodeWithTag(themeOptionTag(choice)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(THEME_DIALOG_TAG) == 0 }
        compose.waitUntil(5_000) { has(SETTINGS_THEME_TAG, label) }
        compose.waitForIdle()
    }

    @Test
    fun backReturnsToTheBoardWithTheMenuClosed() {
        app.start(compose)
        openSettings()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForTag(BOARD_TAG)
        compose.waitUntil(5_000) { compose.onAllNodesWithTagCount(SETTINGS_SCREEN_TAG) == 0 }
        assertFalse(compose.onNodeWithTag("drawer-notes").isDisplayed())
    }
}
