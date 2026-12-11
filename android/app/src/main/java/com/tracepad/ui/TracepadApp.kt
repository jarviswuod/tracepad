package com.tracepad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.tracepad.AppContainer
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.board.BoardScreen
import com.tracepad.ui.board.EditLabelsScreen
import com.tracepad.ui.board.TrashedNoteScreen
import com.tracepad.ui.board.UndoTrash
import com.tracepad.ui.board.rememberBoardUiState
import com.tracepad.ui.editor.EditorScreen
import com.tracepad.ui.history.HistoryScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.UUID

/** Routes. Conflicts and auth join as their tasks are built. */
@Serializable
object BoardRoute

/**
 * A note in the editor. A new note gets its id from the device before it opens. [checklist] starts a new
 * note as a checklist, from the create menu's "List".
 */
@Serializable
data class EditorRoute(val noteId: String, val checklist: Boolean = false)

@Serializable
data class HistoryRoute(val noteId: String)

@Serializable
data class TrashedNoteRoute(val noteId: String)

/** Edit labels, from the side menu. [focusNew] comes from "Create new label": its field opens focused. */
@Serializable
data class EditLabelsRoute(val focusNew: Boolean)

@Composable
fun TracepadApp(container: AppContainer) {
    TracepadTheme {
        var deviceId by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(container) { deviceId = container.awaitStartup() }
        val device = deviceId ?: return@TracepadTheme Box(Modifier.fillMaxSize())

        val repository = container.repository
        val appScope = container.appScope
        val navController = rememberNavController()
        val boardState = rememberBoardUiState()
        var undo by remember { mutableStateOf<UndoTrash?>(null) }

        NavHost(navController = navController, startDestination = BoardRoute) {
            composable<BoardRoute> {
                BoardScreen(
                    repository = repository,
                    appScope = appScope,
                    deviceId = device,
                    state = boardState,
                    undo = undo,
                    onUndoHandled = { undo = null },
                    onCreate = { checklist ->
                        navController.navigate(EditorRoute(UUID.randomUUID().toString(), checklist = checklist))
                    },
                    onOpen = { card ->
                        val route: Any = if (boardState.view == BoardView.Trash) {
                            TrashedNoteRoute(card.note.id)
                        } else {
                            EditorRoute(card.note.id)
                        }
                        navController.navigate(route)
                    },
                    onEditLabels = { focusNew -> navController.navigate(EditLabelsRoute(focusNew)) },
                )
            }
            composable<EditorRoute> { entry ->
                val route = entry.toRoute<EditorRoute>()
                val noteId = route.noteId
                EditorScreen(
                    repository = repository,
                    appScope = appScope,
                    deviceId = device,
                    noteId = noteId,
                    startAsChecklist = route.checklist,
                    draftDebounceMs = container.draftDebounceMs,
                    onLeft = { navController.popBackStack() },
                    onHistory = { editor ->
                        // History opens once the version cut on leaving is written, so it shows that version.
                        val left = editor.leave()
                        appScope.launch {
                            left.join()
                            navController.navigate(HistoryRoute(noteId)) { popUpTo<EditorRoute> { inclusive = true } }
                        }
                    },
                    onTrash = { editor ->
                        val left = editor.leave()
                        appScope.launch {
                            left.join()
                            if (repository.moveToTrash(noteId, device)) undo = UndoTrash(noteId)
                        }
                        navController.popBackStack()
                    },
                    onArchive = { editor ->
                        // Archive or unarchive once the version cut on leaving is written, then go back.
                        val archived = editor.isArchived
                        val left = editor.leave()
                        appScope.launch {
                            left.join()
                            repository.setArchived(noteId, !archived, device)
                        }
                        navController.popBackStack()
                    },
                )
            }
            composable<HistoryRoute> { entry ->
                HistoryScreen(
                    repository = repository,
                    deviceId = device,
                    noteId = entry.toRoute<HistoryRoute>().noteId,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<EditLabelsRoute> { entry ->
                val labels by produceState(emptyList<LabelEntity>()) {
                    repository.boardChanges().collect { value = repository.listLabels() }
                }
                EditLabelsScreen(
                    labels = labels,
                    focusNew = entry.toRoute<EditLabelsRoute>().focusNew,
                    onCreate = { repository.createLabel(it) != null },
                    onRename = { id, name -> repository.renameLabel(id, name) != null },
                    onDelete = { id ->
                        // Deleting the label the board shows sends the board back to Notes.
                        if (boardState.view == BoardView.Label(id)) boardState.show(BoardView.Notes)
                        appScope.launch { repository.deleteLabel(id, device) }
                    },
                    runAction = { action -> appScope.launch { action() } },
                    onBack = { navController.popBackStack() },
                )
            }
            composable<TrashedNoteRoute> { entry ->
                TrashedNoteScreen(
                    repository = repository,
                    appScope = appScope,
                    deviceId = device,
                    noteId = entry.toRoute<TrashedNoteRoute>().noteId,
                    onDone = { navController.popBackStack() },
                )
            }
        }
    }
}
