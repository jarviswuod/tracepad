package com.tracepad

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.ui.board.BOARD_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun opensOnAnEmptyBoard() {
        compose.onNodeWithTag(BOARD_TAG).assertIsDisplayed()
        compose.onNodeWithText("Tracepad").assertIsDisplayed()
        compose.onNodeWithText("Take a note").assertIsDisplayed()
    }
}
