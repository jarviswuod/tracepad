package com.tracepad.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import com.tracepad.AppContainer
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.ThemeChoice
import com.tracepad.ui.board.BoardScreen
import com.tracepad.ui.board.EditLabelsScreen
import com.tracepad.ui.board.TrashedNoteScreen
import com.tracepad.ui.board.UndoTrash
import com.tracepad.ui.board.rememberBoardUiState
import com.tracepad.ui.editor.EditorScreen
import com.tracepad.ui.history.HistoryScreen
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import com.tracepad.data.remote.AuthStatus
import com.tracepad.sync.SyncTrigger
import com.tracepad.sync.syncStatus
import com.tracepad.ui.auth.AccountButton
import com.tracepad.ui.auth.AccountSheet
import com.tracepad.ui.auth.LoginScreen
import com.tracepad.ui.auth.RegisterScreen
import com.tracepad.ui.auth.SyncStatusIcon
import com.tracepad.ui.conflicts.ConflictScreen
import com.tracepad.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable
import java.util.UUID

/** Routes. */
@Serializable
object BoardRoute

@Serializable
object LoginRoute

@Serializable
object RegisterRoute

/** The compare screen for a note's open conflict. */
@Serializable
data class ConflictRoute(val noteId: String)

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

/** Settings, from the side menu. */
@Serializable
object SettingsRoute

/** Edit labels, from the side menu. [focusNew] comes from "Create new label": its field opens focused. */
@Serializable
data class EditLabelsRoute(val focusNew: Boolean)

/** Whether [choice] means the dark theme: System default follows the phone. */
@Composable
fun isDarkTheme(choice: ThemeChoice): Boolean = when (choice) {
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}

/**
 * [openNoteId] is the note of a tapped reminder. It opens in the editor, or read-only if it is in the trash, and
 * [onOpenNoteHandled] clears it. [onDarkTheme] hears the theme in use once startup is done, and again each time
 * it changes, so the activity can match its system bars.
 */
@Composable
fun TracepadApp(
    container: AppContainer,
    openNoteId: String? = null,
    onOpenNoteHandled: () -> Unit = {},
    onDarkTheme: (Boolean) -> Unit = {},
) {
    val themeChoice by container.themeChoice.collectAsState()
    val dark = isDarkTheme(themeChoice)
    TracepadTheme(dark = dark) {
        var deviceId by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(container) { deviceId = container.awaitStartup() }
        val device = deviceId ?: return@TracepadTheme Box(Modifier.fillMaxSize())
        val darkChanged by rememberUpdatedState(onDarkTheme)
        LaunchedEffect(dark) { darkChanged(dark) }

        val repository = container.repository
        val appScope = container.appScope
        val navController = rememberNavController()
        val boardState = rememberBoardUiState()
        var undo by remember { mutableStateOf<UndoTrash?>(null) }
        val sync = container.sync
        var accountSheet by remember { mutableStateOf(false) }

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
                    onConflict = { noteId -> navController.navigate(ConflictRoute(noteId)) },
                    onSettings = { navController.navigate(SettingsRoute) },
                    accountActions = {
                        if (sync != null) {
                            val status by sync.auth.status.collectAsState()
                            val state by sync.engine.state.collectAsState()
                            // A guest has no sync, so no sync icon.
                            if (status != AuthStatus.GUEST) SyncStatusIcon(syncStatus(state))
                            AccountButton(onClick = { accountSheet = true })
                        }
                    },
                )
                if (sync != null && accountSheet) {
                    val status by sync.auth.status.collectAsState()
                    val email by sync.auth.email.collectAsState()
                    val state by sync.engine.state.collectAsState()
                    AccountSheet(
                        status = status,
                        email = email,
                        sync = syncStatus(state),
                        countUnsynced = { sync.store.countPending() },
                        onLogin = { navController.navigate(LoginRoute) },
                        onRegister = { navController.navigate(RegisterRoute) },
                        onSyncNow = { sync.scheduler.request(SyncTrigger.ONLINE) },
                        onLogout = {
                            appScope.launch {
                                sync.scheduler.cancel()
                                sync.auth.logout()
                                sync.engine.refreshWaiting()
                            }
                        },
                        onDismiss = { accountSheet = false },
                    )
                }
            }
            composable<LoginRoute> {
                if (sync != null) {
                    val status by sync.auth.status.collectAsState()
                    LoginScreen(
                        auth = sync.auth,
                        expired = status == AuthStatus.EXPIRED,
                        onDone = { navController.popBackStack(BoardRoute, inclusive = false) },
                        onRegister = {
                            navController.navigate(RegisterRoute) { popUpTo<LoginRoute> { inclusive = true } }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable<RegisterRoute> {
                if (sync != null) {
                    val state by sync.engine.state.collectAsState()
                    RegisterScreen(
                        auth = sync.auth,
                        online = state.online,
                        onDone = { navController.popBackStack(BoardRoute, inclusive = false) },
                        onLogin = {
                            navController.navigate(LoginRoute) { popUpTo<RegisterRoute> { inclusive = true } }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable<ConflictRoute> { entry ->
                ConflictScreen(
                    repository = repository,
                    deviceId = device,
                    noteId = entry.toRoute<ConflictRoute>().noteId,
                    onDone = { navController.popBackStack() },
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
                    openNote = sync?.openNote,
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
            composable<SettingsRoute> {
                SettingsScreen(
                    theme = themeChoice,
                    onTheme = { choice -> appScope.launch { container.setTheme(choice) } },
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

        LaunchedEffect(openNoteId) {
            val noteId = openNoteId ?: return@LaunchedEffect
            onOpenNoteHandled()
            val note = repository.getNote(noteId) ?: return@LaunchedEffect
            val current = navController.currentBackStackEntry
            // Already open in the editor: leave it as it is.
            if (current?.destination?.hasRoute<EditorRoute>() == true && current.toRoute<EditorRoute>().noteId == noteId) {
                return@LaunchedEffect
            }
            navController.navigate(if (note.trashedAt != null) TrashedNoteRoute(noteId) else EditorRoute(noteId))
        }
    }
}
