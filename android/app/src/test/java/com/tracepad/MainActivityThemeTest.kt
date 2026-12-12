package com.tracepad

import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.ThemeChoice
import com.tracepad.ui.board.BOARD_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The running app follows the phone's dark mode, or the theme chosen in Settings: theme colors, system bar
 * icons and the window background.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityThemeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun awaitBoard() {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(BOARD_TAG).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun bars() = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }

    private fun windowBackground() = (compose.activity.window.decorView.background as ColorDrawable).color

    private fun createButtonFill(): Color {
        awaitBoard()
        val pixels = compose.onNodeWithContentDescription("Create note").captureToImage().toPixelMap()
        // Left of the icon, inside the button's container.
        return pixels[pixels.width / 6, pixels.height / 2]
    }

    @Test
    fun lightModeHasDarkBarIcons() {
        awaitBoard()
        assertTrue(bars().isAppearanceLightStatusBars)
        assertTrue(bars().isAppearanceLightNavigationBars)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkModeHasLightBarIcons() {
        awaitBoard()
        assertFalse(bars().isAppearanceLightStatusBars)
        assertFalse(bars().isAppearanceLightNavigationBars)
    }

    @Test
    fun lightWindowBackgroundIsWhite() {
        assertEquals(android.graphics.Color.WHITE, windowBackground())
    }

    @Test
    @Config(qualifiers = "night")
    fun darkWindowBackgroundIsTheDarkPage() {
        assertEquals(0xFF0E1628.toInt(), windowBackground())
    }

    @Test
    fun createButtonIsPrimaryContainerInLight() {
        assertEquals(Color(0xFFFDEBC8), createButtonFill())
    }

    @Test
    @Config(qualifiers = "night")
    fun createButtonIsPrimaryContainerInDark() {
        assertEquals(Color(0xFF4F3E27), createButtonFill())
    }

    private fun choose(choice: ThemeChoice) {
        awaitBoard()
        runBlocking { (compose.activity.application as TracepadApplication).container.setTheme(choice) }
        compose.waitUntil(5_000) { (compose.activity.application as TracepadApplication).container.themeChoice.value == choice }
        compose.waitForIdle()
    }

    @Test
    fun choosingDarkWithThePhoneInLightGivesLightBarIconsAndTheDarkPage() {
        choose(ThemeChoice.DARK)
        assertFalse(bars().isAppearanceLightStatusBars)
        assertFalse(bars().isAppearanceLightNavigationBars)
        assertEquals(0xFF0E1628.toInt(), windowBackground())
        assertEquals(Color(0xFF4F3E27), createButtonFill())
        choose(ThemeChoice.SYSTEM)
        assertTrue("System default follows the light phone again", bars().isAppearanceLightStatusBars)
        assertEquals(android.graphics.Color.WHITE, windowBackground())
    }

    @Test
    @Config(qualifiers = "night")
    fun choosingLightWithThePhoneInDarkGivesDarkBarIconsAndTheWhitePage() {
        choose(ThemeChoice.LIGHT)
        assertTrue(bars().isAppearanceLightStatusBars)
        assertTrue(bars().isAppearanceLightNavigationBars)
        assertEquals(android.graphics.Color.WHITE, windowBackground())
        assertEquals(Color(0xFFFDEBC8), createButtonFill())
    }
}
