package com.tracepad.ui.board

import com.tracepad.domain.ChecklistItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a Keep card shows: checklist rows, the ticked line, the chips, and the swipe fade. */
class NoteCardLogicTest {
    private fun item(id: String, position: Int) = ChecklistItem(id, "Item $id", position.toDouble())

    @Test
    fun aChecklistCardListsUntickedItemsInPositionOrderAndCountsTheTicked() {
        val items = listOf(item("c", 2), item("a", 0), item("b", 1))
        val preview = checklistPreview(items, ticked = setOf("b"))
        assertEquals(listOf("a", "c"), preview.unticked.map { it.id })
        assertEquals(1, preview.tickedCount)
    }

    @Test
    fun aChecklistCardStopsAtEightItemsAndIgnoresTicksForItemsNoLongerThere() {
        val items = (0 until 12).map { item("i$it", it) }
        val preview = checklistPreview(items, ticked = setOf("i0", "gone"))
        assertEquals((1..8).map { "i$it" }, preview.unticked.map { it.id })
        assertEquals(1, preview.tickedCount)
    }

    @Test
    fun theTickedLineSaysItemOrItems() {
        assertEquals("+ 1 ticked item", tickedItemsLabel(1))
        assertEquals("+ 3 ticked items", tickedItemsLabel(3))
    }

    @Test
    fun chipsStopAtTwoThenCountTheRest() {
        assertEquals(emptyList<String>(), cardChips(emptyList()))
        assertEquals(listOf("A", "B"), cardChips(listOf("A", "B")))
        assertEquals(listOf("A", "B", "+1"), cardChips(listOf("A", "B", "C")))
        assertEquals(listOf("A", "B", "+3"), cardChips(listOf("A", "B", "C", "D", "E")))
    }

    @Test
    fun aSwipedCardFadesWithTheDistanceEitherWay() {
        assertEquals(1f, swipeAlpha(0f, 200f), 0f)
        assertEquals(0.5f, swipeAlpha(100f, 200f), 0.001f)
        assertEquals(0.75f, swipeAlpha(-50f, 200f), 0.001f)
        assertEquals(0f, swipeAlpha(400f, 200f), 0f)
        assertEquals("before it is measured", 1f, swipeAlpha(30f, 0f), 0f)
    }
}
