package com.tracepad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.tracepad.ui.board.BoardScreen
import kotlinx.serialization.Serializable

/** Routes. Editor, history, conflicts and auth join as their tasks are built. */
@Serializable
object BoardRoute

@Composable
fun TracepadApp() {
    MaterialTheme {
        val navController = rememberNavController()
        NavHost(navController = navController, startDestination = BoardRoute) {
            composable<BoardRoute> { BoardScreen() }
        }
    }
}
