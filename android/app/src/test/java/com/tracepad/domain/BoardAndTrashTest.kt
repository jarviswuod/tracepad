package com.tracepad.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class BoardAndTrashTest {
    private val t0 = Instant.parse("2025-03-01T08:00:00Z")

    private fun key(id: String, pinned: Boolean, created: Long, updated: Long) =
        BoardKey(id, pinned, t0.plusSeconds(created), t0.plusSeconds(updated))

    @Test
    fun pinnedFirstThenNewestEditedOrCreated() {
        val notes = listOf(
            key("a", pinned = false, created = 1, updated = 9),
            key("b", pinned = true, created = 2, updated = 2),
            key("c", pinned = false, created = 3, updated = 3),
            key("d", pinned = true, created = 4, updated = 1),
        )
        assertEquals(listOf("b", "d", "a", "c"), orderBoard(notes, BoardSort.EDITED) { it }.map { it.id })
        assertEquals(listOf("d", "b", "c", "a"), orderBoard(notes, BoardSort.CREATED) { it }.map { it.id })
    }

    @Test
    fun theSameTimeKeepsTheSmallerIdFirst() {
        val notes = listOf(key("z", false, 1, 1), key("m", false, 1, 1))
        assertEquals(listOf("m", "z"), orderBoard(notes, BoardSort.EDITED) { it }.map { it.id })
    }

    @Test
    fun trashExpiresAfterThirtyDaysNotAtThirty() {
        assertFalse(isTrashExpired(t0, t0.plus(Duration.ofDays(30))))
        assertTrue(isTrashExpired(t0, t0.plus(Duration.ofDays(30)).plusMillis(1)))
    }

    @Test
    fun daysLeftCountDownByFullDays() {
        assertEquals(30, daysLeftInTrash(t0, t0))
        assertEquals(30, daysLeftInTrash(t0, t0.plus(Duration.ofHours(23))))
        assertEquals(29, daysLeftInTrash(t0, t0.plus(Duration.ofDays(1))))
        assertEquals(1, daysLeftInTrash(t0, t0.plus(Duration.ofDays(29))))
        assertEquals(0, daysLeftInTrash(t0, t0.plus(Duration.ofDays(40))))
        assertEquals(30, daysLeftInTrash(t0, t0.minusSeconds(5)))
    }
}
