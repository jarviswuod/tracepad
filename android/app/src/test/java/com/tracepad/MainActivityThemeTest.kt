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
import com.tracepad.ui.board.BOARD_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The running app uses TracepadTheme and light system bars, even with the phone in dark mode. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "night")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityThemeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun awaitBoard() {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(BOARD_TAG).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun systemBarIconsAreDark() {
        awaitBoard()
        val window = compose.activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        assertTrue(bars.isAppearanceLightStatusBars)
        assertTrue(bars.isAppearanceLightNavigationBars)
    }

    @Test
    fun windowBackgroundIsWhite() {
        val background = compose.activity.window.decorView.background
        assertEquals(android.graphics.Color.WHITE, (background as ColorDrawable).color)
    }

    @Test
    fun createButtonIsKeepYellow() {
        awaitBoard()
        val pixels = compose.onNodeWithContentDescription("Create note").captureToImage().toPixelMap()
        // Left of the icon, inside the button's container.
        assertEquals(Color(0xFFFEEFC3), pixels[pixels.width / 6, pixels.height / 2])
    }
}
