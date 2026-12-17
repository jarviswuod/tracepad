package com.tracepad

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.ui.board.BOARD_TAG
import com.tracepad.ui.board.HOME_SEARCH_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun opensOnAnEmptyBoard() {
        // The board shows once startup cleanup has run.
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(BOARD_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        // Notes has Keep's search bar in place of a title.
        compose.onNode(hasText("Tracepad") and hasAnyAncestor(hasTestTag(BOARD_TAG))).assertDoesNotExist()
        compose.onNodeWithTag(HOME_SEARCH_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithText("Search your notes").assertIsDisplayed()
        compose.onNodeWithText("Take a note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Create note").assertIsDisplayed()
        compose.onNodeWithContentDescription("Main menu").assertIsDisplayed()
    }
}
