package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.AppContainer
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.noteCardTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The real app drawn in light and in dark: note colors, the side menu's selected item, and text. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db)
    }

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** A red note and a default one, then the board. */
    private fun start() {
        runBlocking {
            val device = repo.deviceId()
            repo.commit("red", device, null, TextContent(null, null), TextContent("Red title", null))
            repo.commit("plain", device, null, TextContent(null, null), TextContent("Plain title", null))
            repo.setColor("red", "#f28b82")
        }
        compose.setContent { TracepadApp(AppContainer(repo, scope)) }
        compose.waitUntil(10_000) { exists(hasTestTag(BOARD_TAG)) }
        compose.waitUntil(10_000) { exists(hasTestTag(noteCardTag("red"))) }
        compose.waitForIdle()
    }

    private fun near(a: Color, b: Color) =
        abs(a.red - b.red) < 0.02f && abs(a.green - b.green) < 0.02f && abs(a.blue - b.blue) < 0.02f

    /** A pixel of the card's fill: right of the short title, halfway down. */
    private fun cardFill(noteId: String): Color {
        val pixels = compose.onNodeWithTag(noteCardTag(noteId)).captureToImage().toPixelMap()
        return pixels[pixels.width * 9 / 10, pixels.height / 2]
    }

    /** The middle of the card's top edge: the border on a default card, the fill on a colored one. */
    private fun cardTopEdge(noteId: String): Color {
        val pixels = compose.onNodeWithTag(noteCardTag(noteId)).captureToImage().toPixelMap()
        // Half of the 1dp border down from the top.
        return pixels[pixels.width / 2, (compose.density.density / 2).toInt()]
    }

    private fun textColor(text: String): Color {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text), useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first().layoutInput.style.color
    }

    /** The selected Notes item's pill, sampled at its far end past the text. */
    private fun selectedMenuFill(): Color {
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitUntil(5_000) { exists(hasTestTag("drawer-notes")) }
        compose.waitForIdle()
        val image = compose.onNodeWithTag("drawer-notes").captureToImage().toPixelMap()
        return image[image.width - 24, image.height / 2]
    }

    @Test
    fun lightRedCardIsTheStoredRed() {
        start()
        assertTrue(near(cardFill("red"), Color(0xFFF28B82)))
        assertTrue("a colored card has no border", near(cardTopEdge("red"), Color(0xFFF28B82)))
        assertTrue(near(cardFill("plain"), Color(0xFFFFFFFF)))
        assertTrue("a default card keeps its border", near(cardTopEdge("plain"), Color(0xFFE4E0D6)))
    }

    @Test
    @Config(qualifiers = "night")
    fun darkRedCardIsTheDarkRed() {
        start()
        assertTrue(near(cardFill("red"), Color(0xFF5C2B29)))
        assertTrue("a colored card has no border", near(cardTopEdge("red"), Color(0xFF5C2B29)))
        assertTrue(near(cardFill("plain"), Color(0xFF0E1628)))
        assertTrue("a default card keeps its border", near(cardTopEdge("plain"), Color(0xFF33405E)))
    }

    @Test
    fun lightTitleTextIsNavy() {
        start()
        assertEquals(Color(0xFF14213D), textColor("Red title"))
        assertEquals(Color(0xFF14213D), textColor("Plain title"))
    }

    @Test
    @Config(qualifiers = "night")
    fun darkTitleTextIsCream() {
        start()
        assertEquals(Color(0xFFF7F4EC), textColor("Red title"))
        assertEquals(Color(0xFFF7F4EC), textColor("Plain title"))
    }

    @Test
    fun lightSelectedMenuItemIsPaleAmber() {
        start()
        assertEquals(Color(0xFFFDEBC8), selectedMenuFill())
    }

    @Test
    @Config(qualifiers = "night")
    fun darkSelectedMenuItemIsDarkAmber() {
        start()
        assertEquals(Color(0xFF4F3E27), selectedMenuFill())
    }

    @Test
    @Config(qualifiers = "night")
    fun darkLogoMarkHasACreamEdge() {
        start()
        compose.onNodeWithContentDescription("Main menu").performClick()
        compose.waitUntil(5_000) { exists(hasTestTag(com.tracepad.ui.board.DRAWER_LOGO_MARK_TAG)) }
        compose.waitForIdle()
        val mark = compose.onNodeWithTag(com.tracepad.ui.board.DRAWER_LOGO_MARK_TAG, useUnmergedTree = true)
            .captureToImage().toPixelMap()
        // The middle of the top edge: cream at 12% over the navy tile, lighter than the bare navy.
        val edge = mark[mark.width / 2, 0]
        val navy = Color(0xFF14213D)
        assertTrue("edge is lighter than the tile", edge.red > navy.red + 0.03f)
    }
}
