package com.tracepad.ui.board

import androidx.compose.runtime.saveable.SaverScope
import com.tracepad.data.local.BoardView
import com.tracepad.domain.BoardSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search screen's open state, words and switch: kept across rotation, cleared on closing. */
class BoardUiStateTest {
    private fun searching() = BoardUiState(BoardView.Notes, BoardSort.EDITED, grid = true).apply {
        openSearch()
        query = "apple"
        includeArchived = true
    }

    @Test
    fun closingTheSearchScreenClearsTheWordsAndTheSwitch() {
        val state = searching()
        state.closeSearch()
        assertFalse(state.searchOpen)
        assertEquals("", state.query)
        assertFalse(state.includeArchived)
    }

    @Test
    fun choosingAnotherViewClosesTheSearchScreen() {
        val state = searching()
        state.show(BoardView.Archive)
        assertFalse(state.searchOpen)
        assertEquals("", state.query)
        assertFalse(state.includeArchived)
    }

    @Test
    fun theOpenSearchScreenSurvivesRotation() {
        val state = searching().apply { sort = BoardSort.CREATED; grid = false }
        val saved = with(BoardUiState.Saver) { SaverScope { true }.save(state) }!!
        val restored = BoardUiState.Saver.restore(saved)!!
        assertTrue(restored.searchOpen)
        assertEquals("apple", restored.query)
        assertTrue(restored.includeArchived)
        assertEquals(BoardView.Notes, restored.view)
        assertEquals(BoardSort.CREATED, restored.sort)
        assertFalse(restored.grid)
    }

    @Test
    fun closingALabelPagesSearchReturnsToThatLabel() {
        val state = BoardUiState(BoardView.Label("L1"), BoardSort.EDITED, grid = true).apply {
            openSearch()
            query = "apple"
        }
        assertTrue(state.searchOpen)
        state.closeSearch()
        assertFalse(state.searchOpen)
        assertEquals("", state.query)
        assertEquals(BoardView.Label("L1"), state.view)
    }
}
