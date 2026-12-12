package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.AppContainer
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.ThemeChoice
import com.tracepad.data.local.ThemePreferenceStore
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.settings.SETTINGS_SCREEN_TAG
import com.tracepad.ui.settings.SETTINGS_THEME_TAG
import com.tracepad.ui.settings.THEME_DIALOG_TAG
import com.tracepad.ui.settings.themeOptionTag
import com.tracepad.ui.settings.themeRadioTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** The side menu's Settings, the Settings screen, and the theme dialog, with the choice applied at once. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val dir = TemporaryFolder()

    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        ioScope.cancel()
        db.close()
    }

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun existsMerged(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(tag: String) {
        compose.waitUntil(10_000) { exists(hasTestTag(tag)) }
        compose.waitForIdle()
    }

    private fun start(container: AppContainer = AppContainer(repo, scope), onDark: (Boolean) -> Unit = {}) {
        compose.setContent { TracepadApp(container, onDarkTheme = onDark) }
        waitFor(BOARD_TAG)
    }

    private fun openMenu() {
        compose.onNodeWithContentDescription("Main menu").performClick()
        waitFor("drawer-settings")
    }

    private fun openSettings() {
        openMenu()
        compose.onNodeWithTag("drawer-settings").performClick()
        waitFor(SETTINGS_SCREEN_TAG)
    }

    private fun openDialog() {
        compose.onNodeWithTag(SETTINGS_THEME_TAG).performClick()
        waitFor(THEME_DIALOG_TAG)
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun textBounds(text: String) = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun dp(px: Float): Float = px / compose.density.density
    private fun assertDp(message: String, expected: Dp, px: Float) = assertEquals(message, expected.value, dp(px), 0.5f)

    private fun textStyle(text: String) = mutableListOf<TextLayoutResult>().also {
        compose.onNode(hasText(text), useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it)
    }.first().layoutInput.style

    private fun near(a: Color, b: Color) =
        abs(a.red - b.red) < 0.02f && abs(a.green - b.green) < 0.02f && abs(a.blue - b.blue) < 0.02f

    /** The settings page's background, below the theme row. */
    private fun pageColor(): Color {
        val pixels = compose.onNodeWithTag(SETTINGS_SCREEN_TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height * 3 / 4]
    }

    private fun themeIsShown(label: String) =
        compose.onAllNodes(hasTestTag(SETTINGS_THEME_TAG) and hasText(label)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun settingsComesAfterTrashAndADividerAndIsNeverSelected() {
        start()
        openMenu()
        val trash = bounds("drawer-trash")
        val settings = bounds("drawer-settings")
        // The 8dp, 1dp, 8dp divider sits between them.
        assertDp("divider gap", 17.dp, settings.top - trash.bottom)
        compose.onNodeWithTag("drawer-settings").assertHeightIsEqualTo(56.dp).assertIsNotSelected()
        assertTrue(existsMerged(hasTestTag("drawer-settings") and hasText("Settings")))
        // Same 12dp inset and width as the other items.
        assertEquals(trash.left, settings.left, 0.5f)
        assertEquals(trash.width, settings.width, 0.5f)
        // Not even while Settings is open.
        compose.onNodeWithTag("drawer-settings").performClick()
        waitFor(SETTINGS_SCREEN_TAG)
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(BOARD_TAG)
        openMenu()
        compose.onNodeWithTag("drawer-settings").assertIsNotSelected()
        compose.onNodeWithTag("drawer-notes").assertIsSelected()
    }

    @Test
    fun theSettingsScreenHasTheTopBarDisplayAndThemeRows() {
        start()
        openSettings()
        assertFalse("the menu closed", compose.onNodeWithTag("drawer-notes").isDisplayed())
        val screen = bounds(SETTINGS_SCREEN_TAG)

        compose.onNodeWithContentDescription("Back").assertExists()
        val title = textStyle("Settings")
        assertEquals(22.sp, title.fontSize)
        assertEquals(FontWeight.Normal, title.fontWeight)
        assertEquals(Color(0xFF080D18), title.color)

        val heading = textBounds("Display")
        val headingStyle = textStyle("Display")
        assertEquals(14.sp, headingStyle.fontSize)
        assertEquals(FontWeight.Medium, headingStyle.fontWeight)
        assertEquals("primary", Color(0xFF080D18), headingStyle.color)
        assertDp("16dp from the start", 16.dp, heading.left - screen.left)
        assertDp("64dp bar, then 24dp", 88.dp, heading.top - screen.top)

        val row = bounds(SETTINGS_THEME_TAG)
        compose.onNodeWithTag(SETTINGS_THEME_TAG).assertHeightIsAtLeast(72.dp)
        assertDp("8dp below the heading", 8.dp, row.top - heading.bottom)
        assertEquals("full width", screen.width, row.width, 0.5f)
        assertDp("16dp start padding", 16.dp, textBounds("Theme").left - row.left)
        assertEquals(16.sp, textStyle("Theme").fontSize)
        assertEquals(Color(0xFF080D18), textStyle("Theme").color)
        assertEquals(14.sp, textStyle("System default").fontSize)
        assertEquals("onSurfaceVariant", Color(0xFF5A6478), textStyle("System default").color)
        assertTrue(textBounds("Theme").bottom <= textBounds("System default").top)
        assertTrue(themeIsShown("System default"))
        // Nothing else: no other settings.
        assertFalse(exists(hasText("Add new items to bottom")))
        assertTrue(near(pageColor(), Color(0xFFFFFFFF)))
    }

    @Test
    fun theDialogListsLightDarkSystemWithTheCurrentOneSelected() {
        start()
        openSettings()
        openDialog()
        // The dialog's title, not the row's "Theme": the last one in the tree.
        val titleResults = mutableListOf<TextLayoutResult>()
        compose.onAllNodes(hasText("Theme"), useUnmergedTree = true).fetchSemanticsNodes().last()
            .config[SemanticsActions.GetTextLayoutResult].action!!(titleResults)
        assertEquals(24.sp, titleResults.first().layoutInput.style.fontSize)

        val rows = listOf(ThemeChoice.LIGHT to "Light", ThemeChoice.DARK to "Dark", ThemeChoice.SYSTEM to "System default")
        val tops = rows.map { (choice, _) -> bounds(themeOptionTag(choice)).top }
        assertEquals("Light, Dark, System default", tops.sorted(), tops)
        val dialog = bounds(THEME_DIALOG_TAG)
        for ((choice, label) in rows) {
            assertTrue(existsMerged(hasTestTag(themeOptionTag(choice)) and hasText(label)))
            compose.onNodeWithTag(themeOptionTag(choice)).assertHeightIsEqualTo(56.dp)
            val radio = bounds(themeRadioTag(choice))
            assertDp("radio 24dp from the dialog's start", 24.dp, radio.left - dialog.left)
            // The dialog's words, not the row's "System default" behind it: the last one in the tree.
            val words = compose.onAllNodes(hasText(label), useUnmergedTree = true).fetchSemanticsNodes().last()
            assertDp("words 16dp after the radio", 16.dp, words.boundsInRoot.left - radio.right)
            val results = mutableListOf<TextLayoutResult>()
            words.config[SemanticsActions.GetTextLayoutResult].action!!(results)
            assertEquals("bodyLarge", 16.sp, results.first().layoutInput.style.fontSize)
        }
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.SYSTEM)).assertIsSelected()
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.LIGHT)).assertIsNotSelected()
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.DARK)).assertIsNotSelected()
        compose.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun choosingDarkClosesTheDialogAndTurnsTheAppDarkWithThePhoneInLight() {
        val container = AppContainer(repo, scope)
        start(container)
        openSettings()
        openDialog()
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.DARK)).performClick()
        compose.waitUntil(5_000) { !exists(hasTestTag(THEME_DIALOG_TAG)) }
        compose.waitUntil(5_000) { themeIsShown("Dark") }
        compose.waitForIdle()
        assertEquals(ThemeChoice.DARK, container.themeChoice.value)
        assertTrue(near(pageColor(), Color(0xFF080D18)))
        assertEquals("text turns cream", Color(0xFFF7F4EC), textStyle("Settings").color)
        // Back on the board, it is dark too, with the menu closed.
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(BOARD_TAG)
        assertFalse(compose.onNodeWithTag("drawer-notes").isDisplayed())
        val board = compose.onNodeWithTag(BOARD_TAG).captureToImage().toPixelMap()
        assertTrue(near(board[board.width / 2, board.height / 2], Color(0xFF080D18)))
    }

    @Test
    fun cancelChangesNothing() {
        val container = AppContainer(repo, scope)
        start(container)
        openSettings()
        openDialog()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitUntil(5_000) { !exists(hasTestTag(THEME_DIALOG_TAG)) }
        compose.waitForIdle()
        assertTrue(themeIsShown("System default"))
        assertEquals(ThemeChoice.SYSTEM, container.themeChoice.value)
        assertTrue(near(pageColor(), Color(0xFFFFFFFF)))
    }

    @Test
    fun backReturnsToTheBoardWithTheMenuClosed() {
        start()
        openSettings()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(BOARD_TAG)
        assertFalse(exists(hasTestTag(SETTINGS_SCREEN_TAG)))
        assertFalse(compose.onNodeWithTag("drawer-notes").isDisplayed())
    }

    @Test
    @Config(qualifiers = "night")
    fun lightOverridesAPhoneInDarkModeAndSystemFollowsIt() {
        val container = AppContainer(repo, scope)
        val seen = mutableListOf<Boolean>()
        start(container) { seen += it }
        openSettings()
        assertTrue("System default follows the dark phone", near(pageColor(), Color(0xFF080D18)))
        openDialog()
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.LIGHT)).performClick()
        compose.waitUntil(5_000) { themeIsShown("Light") }
        compose.waitForIdle()
        assertTrue(near(pageColor(), Color(0xFFFFFFFF)))
        assertEquals("the activity hears each change", listOf(true, false), seen)
    }

    @Test
    fun aStoredDarkChoiceIsTheFirstThemeTheAppReports() {
        val store = ThemePreferenceStore(
            PreferenceDataStoreFactory.create(scope = ioScope) { File(dir.root, "settings.preferences_pb") },
        )
        runBlocking { store.set(ThemeChoice.DARK) }
        val seen = mutableListOf<Boolean>()
        start(AppContainer(repo, scope, themePreferences = store)) { seen += it }
        assertEquals("dark from the first report, never light", listOf(true), seen)
        val board = compose.onNodeWithTag(BOARD_TAG).captureToImage().toPixelMap()
        assertTrue(near(board[board.width / 2, board.height / 2], Color(0xFF080D18)))
        // Choosing Light saves it in the store.
        openSettings()
        assertTrue(themeIsShown("Dark"))
        openDialog()
        compose.onNodeWithTag(themeOptionTag(ThemeChoice.LIGHT)).performClick()
        compose.waitUntil(5_000) { themeIsShown("Light") }
        assertEquals(ThemeChoice.LIGHT, runBlocking { store.choice.first() })
    }
}
