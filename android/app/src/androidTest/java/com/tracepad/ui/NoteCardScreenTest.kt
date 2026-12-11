package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteLabelEntity
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.BOARD_GRID_TAG
import com.tracepad.ui.board.cardChipsTag
import com.tracepad.ui.board.cardItemTag
import com.tracepad.ui.board.headingTag
import com.tracepad.ui.board.noteCardTag
import com.tracepad.ui.editor.EDITOR_TAG
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Keep's note cards on the board (task 33.5). */
@RunWith(AndroidJUnit4::class)
class NoteCardScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = TestApp()

    @After
    fun close() = app.close()

    private fun inCard(noteId: String) = hasAnyAncestor(hasTestTag(noteCardTag(noteId)))

    private fun cardText(noteId: String, text: String) =
        compose.onNode(hasText(text) and inCard(noteId), useUnmergedTree = true)

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    private fun label(id: String, name: String, noteId: String) = runBlocking {
        app.db.labelDao().upsertLabel(LabelEntity(id, null, name, app.now))
        app.db.labelDao().upsertNoteLabel(NoteLabelEntity(noteId, id, false, app.now))
    }

    private fun checklist(noteId: String, title: String, items: List<ChecklistItem>) = runBlocking {
        app.now = app.now.plusSeconds(1)
        app.repository.commit(noteId, app.deviceId, null, TextContent(null, null), ChecklistContent(title, items))
    }

    @Test
    fun theTitleIs16spAndTheBody14sp() {
        app.note("a", "Alpha", "Some words")
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        assertEquals(16.sp, cardText("a", "Alpha").textLayout().layoutInput.style.fontSize)
        assertEquals(14.sp, cardText("a", "Some words").textLayout().layoutInput.style.fontSize)
    }

    @Test
    fun theBodyStopsAtTenLinesInGridAndSixInList() {
        val body = (1..14).joinToString("\n") { "Line $it" }
        app.note("a", "Long", body)
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        val grid = cardText("a", body).textLayout()
        assertEquals(10, grid.lineCount)
        assertTrue(grid.hasVisualOverflow)
        compose.onNodeWithContentDescription("List view").performClick()
        compose.waitUntil { cardText("a", body).textLayout().lineCount == 6 }
        assertTrue(cardText("a", body).textLayout().hasVisualOverflow)
    }

    @Test
    fun threeLabelsShowTwoChipsAndPlusOne() {
        app.note("a", "Alpha")
        label("L1", "Errands", "a")
        label("L2", "Home", "a")
        label("L3", "Work", "a")
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        val inChips = hasAnyAncestor(hasTestTag(cardChipsTag("a")))
        for (chip in listOf("Errands", "Home", "+1")) {
            compose.onNode(hasText(chip) and inChips, useUnmergedTree = true).assertExists()
        }
        compose.onNode(hasText("Work") and inChips, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aChecklistCardShowsUntickedRowsAndCountsTheTicked() {
        val milk = ChecklistItem("milk", "Milk", 0.0)
        val eggs = ChecklistItem("eggs", "Eggs", 1.0)
        val tea = ChecklistItem("tea", "Tea", 2.0)
        checklist("shop", "Shop", listOf(milk, eggs, tea))
        runBlocking { app.repository.setChecklistTick("shop", "eggs", true, app.deviceId) }
        app.start(compose)
        compose.waitForTag(noteCardTag("shop"))
        compose.onNodeWithTag(cardItemTag("shop", "milk"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(cardItemTag("shop", "tea"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(cardItemTag("shop", "eggs"), useUnmergedTree = true).assertDoesNotExist()
        cardText("shop", "+ 1 ticked item").assertExists()
        cardText("shop", "Eggs").assertDoesNotExist()
        // Milk sits above Tea, in position order.
        val milkTop = compose.onNodeWithTag(cardItemTag("shop", "milk"), useUnmergedTree = true).getBoundsInRoot().top
        val teaTop = compose.onNodeWithTag(cardItemTag("shop", "tea"), useUnmergedTree = true).getBoundsInRoot().top
        assertTrue(milkTop < teaTop)
    }

    @Test
    fun headingsSitAboveTheirCardsWithKeepsSpacing() {
        // Bodies keep the cards taller than the 48dp touch minimum, which would otherwise center them lower.
        app.note("a", "Alpha", "First line\nSecond line")
        app.note("b", "Bravo", "First line\nSecond line")
        runBlocking { app.db.noteDao().upsertNote(app.db.noteDao().getNote("b")!!.copy(isPinned = true)) }
        app.start(compose)
        compose.waitForTag(noteCardTag("a"))
        val grid = compose.onNodeWithTag(BOARD_GRID_TAG).getBoundsInRoot()
        val pinned = compose.onNodeWithTag(headingTag("Pinned"), useUnmergedTree = true).getBoundsInRoot()
        val others = compose.onNodeWithTag(headingTag("Others"), useUnmergedTree = true).getBoundsInRoot()
        val pinnedCard = compose.onNodeWithTag(noteCardTag("b")).getBoundsInRoot()
        val otherCard = compose.onNodeWithTag(noteCardTag("a")).getBoundsInRoot()
        assertEquals(16f, (pinned.left - grid.left).value, 0.5f)
        assertEquals(12f, (pinned.top - grid.top).value, 0.5f)
        assertEquals(8f, (pinnedCard.top - pinned.bottom).value, 0.5f)
        assertEquals(12f, (others.top - pinnedCard.bottom).value, 0.5f)
        assertEquals(8f, (otherCard.top - others.bottom).value, 0.5f)
        cardText("a", "Alpha").assertExists()
        compose.onNode(hasText("PINNED"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("OTHERS"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun aWhiteCardHasAGreyEdgeAndAColoredCardNone() {
        app.note("white", "White")
        app.note("red", "Red")
        runBlocking { app.db.noteDao().upsertNote(app.db.noteDao().getNote("red")!!.copy(color = "#f28b82")) }
        app.start(compose)
        compose.waitForTag(noteCardTag("red"))
        fun topEdge(noteId: String): Color {
            val pixels = compose.onNodeWithTag(noteCardTag(noteId)).captureToImage().toPixelMap()
            return pixels[pixels.width / 2, 1]
        }
        fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.04f && abs(a.green - b.green) < 0.04f &&
            abs(a.blue - b.blue) < 0.04f
        assertTrue("white card edge", near(topEdge("white"), Color(0xFFE0E0E0)))
        assertTrue("red card edge", near(topEdge("red"), Color(0xFFF28B82)))
    }

    @Test
    fun swipingLeftArchivesAndTappingOpens() {
        app.note("keep", "Keep me")
        app.note("swipe", "Swipe me")
        app.start(compose)
        compose.waitForTag(noteCardTag("swipe"))
        compose.onNodeWithTag(noteCardTag("swipe")).performTouchInput { swipeLeft() }
        compose.waitUntil { compose.onAllNodesWithTagCount(noteCardTag("swipe")) == 0 }
        assertTrue(runBlocking { app.db.noteDao().getNote("swipe")!!.isArchived })
        compose.onNodeWithTag(noteCardTag("keep")).performClick()
        compose.waitForTag(EDITOR_TAG)
    }
}
