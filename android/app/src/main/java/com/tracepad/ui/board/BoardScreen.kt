package com.tracepad.ui.board

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.tracepad.R
import com.tracepad.data.local.BoardCard
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteRepository
import com.tracepad.domain.BoardSort
import com.tracepad.ui.LogoMark
import com.tracepad.ui.LogoWordmark
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.TracepadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

const val BOARD_TAG = "board"
const val BOARD_GRID_TAG = "board-grid"
const val DRAWER_LOGO_TAG = "drawer-logo"
const val DRAWER_LOGO_MARK_TAG = "drawer-logo-mark"
const val DRAWER_LOGO_WORDMARK_TAG = "drawer-logo-wordmark"

/** How long the "Undo" snackbar stays after a note is moved to the trash, as on the web. */
const val UNDO_SNACKBAR_MS = 5_000L

/**
 * Which list the board shows, its sort, grid or list, and the search. Kept across screens and rotation.
 * Search follows the page: choosing another view clears the box and turns the archived switch off.
 * On Notes and label pages, [searchOpen] says whether the search screen covers the board.
 */
class BoardUiState(
    view: BoardView,
    sort: BoardSort,
    grid: Boolean,
    query: String = "",
    includeArchived: Boolean = false,
    searchOpen: Boolean = false,
) {
    var view by mutableStateOf(view)
        private set
    var sort by mutableStateOf(sort)
    var grid by mutableStateOf(grid)
    var query by mutableStateOf(query)
    var includeArchived by mutableStateOf(includeArchived)
    var searchOpen by mutableStateOf(searchOpen)
        private set

    fun show(next: BoardView) {
        if (next == view) return
        view = next
        query = ""
        includeArchived = false
        searchOpen = false
    }

    fun openSearch() {
        searchOpen = true
    }

    /** Closing the search screen clears the words and turns the archived switch off. */
    fun closeSearch() {
        searchOpen = false
        query = ""
        includeArchived = false
    }

    companion object {
        private const val LABEL = "label:"

        private fun key(view: BoardView): String = when (view) {
            BoardView.Notes -> "notes"
            BoardView.Reminders -> "reminders"
            BoardView.Archive -> "archive"
            BoardView.Trash -> "trash"
            is BoardView.Label -> LABEL + view.labelId
        }

        private fun view(key: String): BoardView = when {
            key == "reminders" -> BoardView.Reminders
            key == "archive" -> BoardView.Archive
            key == "trash" -> BoardView.Trash
            key.startsWith(LABEL) -> BoardView.Label(key.removePrefix(LABEL))
            else -> BoardView.Notes
        }

        val Saver = listSaver<BoardUiState, Any>(
            save = { listOf(key(it.view), it.sort.name, it.grid, it.query, it.includeArchived, it.searchOpen) },
            restore = {
                BoardUiState(
                    view(it[0] as String), BoardSort.valueOf(it[1] as String), it[2] as Boolean,
                    it[3] as String, it[4] as Boolean, it[5] as Boolean,
                )
            },
        )
    }
}

@Composable
fun rememberBoardUiState(): BoardUiState =
    rememberSaveable(saver = BoardUiState.Saver) { BoardUiState(BoardView.Notes, BoardSort.EDITED, grid = true) }

/** A note that was just moved to the trash. [key] tells two trashings of the same note apart. */
data class UndoTrash(val noteId: String, val key: Long = System.nanoTime())

private fun viewTitle(view: BoardView, labels: List<LabelEntity>, appName: String): String = when (view) {
    BoardView.Notes -> appName
    BoardView.Reminders -> "Reminders"
    BoardView.Archive -> "Archive"
    BoardView.Trash -> "Trash"
    is BoardView.Label -> labels.firstOrNull { it.id == view.labelId }?.name ?: "Labels"
}

/**
 * The Keep-style board: cards in a grid or a list, pinned first, two sorts. The top-left menu opens
 * Notes, Reminders, Labels, Archive and Trash. Swiping a card archives it. The board re-reads after
 * every local write, and after sync writes once sync exists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(
    repository: NoteRepository,
    appScope: CoroutineScope,
    deviceId: String,
    state: BoardUiState,
    undo: UndoTrash?,
    onUndoHandled: () -> Unit,
    onCreate: (checklist: Boolean) -> Unit,
    onOpen: (BoardCard) -> Unit,
    onEditLabels: (focusNew: Boolean) -> Unit,
    /** Opens the compare screen for a note with a conflict badge. */
    onConflict: (noteId: String) -> Unit = {},
    /** The sync icon and the account button, at the end of the Notes search bar. */
    accountActions: @Composable () -> Unit = {},
    /** Opens the Settings screen, from the side menu. */
    onSettings: () -> Unit = {},
) {
    val view = state.view
    val sort = state.sort
    val cards by produceState<List<BoardCard>?>(null, view, sort) {
        repository.boardChanges().collect { value = repository.listBoard(view, sort) }
    }
    val labels by produceState(emptyList<LabelEntity>()) {
        repository.boardChanges().collect { value = repository.listLabels() }
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val uiScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var confirmEmpty by remember { mutableStateOf(false) }
    var sortSheet by remember { mutableStateOf(false) }
    // Hoisted so the board keeps its place while the search screen covers it.
    val gridState = rememberLazyStaggeredGridState()
    val homeBar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // The other pages' bar stays put and only changes color once the board is under it.
    val pageBar = TopAppBarDefaults.pinnedScrollBehavior()
    LaunchedEffect(view) {
        homeBar.state.heightOffset = 0f
        pageBar.state.contentOffset = 0f
    }

    LaunchedEffect(undo) {
        val trashed = undo ?: return@LaunchedEffect
        val result = withTimeoutOrNull(UNDO_SNACKBAR_MS) {
            snackbar.showSnackbar("Note moved to trash", actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
        }
        if (result == SnackbarResult.ActionPerformed) {
            appScope.launch { repository.restoreFromTrash(trashed.noteId, deviceId) }
        }
        onUndoHandled()
    }

    fun select(next: BoardView) {
        state.show(next)
        uiScope.launch { drawer.close() }
    }

    val onNotes = view == BoardView.Notes
    // Notes and label pages search on their own screen; a label page's search stays inside the label.
    val searchable = onNotes || view is BoardView.Label
    if (searchable && state.searchOpen) {
        SearchScreen(repository, appScope, deviceId, state, snackbar, onOpen)
    } else ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f),
        drawerContent = {
            SideMenu(
                drawer = drawer,
                view = view,
                labels = labels,
                onSelect = ::select,
                onEditLabels = { focusNew ->
                    // Closed at once, so the board is saved with the menu shut and Back returns to it that way.
                    uiScope.launch {
                        drawer.snapTo(DrawerValue.Closed)
                        onEditLabels(focusNew)
                    }
                },
                onSettings = {
                    // Closed at once, as for Edit labels, so Back from Settings finds the menu shut.
                    uiScope.launch {
                        drawer.snapTo(DrawerValue.Closed)
                        onSettings()
                    }
                },
            )
        },
    ) {
        // The create menu sits over the whole page, so a tap anywhere outside it closes it.
        val showCreate = view != BoardView.Archive && view != BoardView.Trash
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                modifier = Modifier.testTag(BOARD_TAG)
                    .nestedScroll(if (onNotes) homeBar.nestedScrollConnection else pageBar.nestedScrollConnection),
                topBar = {
                    if (onNotes) {
                        HomeTopBar(
                            scrollBehavior = homeBar,
                            grid = state.grid,
                            onMenu = { uiScope.launch { drawer.open() } },
                            onSearch = state::openSearch,
                            onToggleGrid = { state.grid = !state.grid },
                            onSort = { sortSheet = true },
                            trailing = accountActions,
                        )
                    } else {
                        PageTopBar(
                            title = viewTitle(view, labels, stringResource(R.string.app_name)),
                            scrollBehavior = pageBar,
                            grid = state.grid,
                            onMenu = { uiScope.launch { drawer.open() } },
                            onToggleGrid = { state.grid = !state.grid },
                            onSort = { sortSheet = true },
                            onSearch = if (view is BoardView.Label) state::openSearch else null,
                            onEmptyTrash = if (view == BoardView.Trash) ({ confirmEmpty = true }) else null,
                            canEmptyTrash = !cards.isNullOrEmpty(),
                        )
                    }
                },
                snackbarHost = {
                    SnackbarHost(snackbar, Modifier.padding(bottom = if (showCreate) CREATE_BUTTON_CLEARANCE else 0.dp))
                },
            ) { padding ->
                val shown = cards ?: return@Scaffold Box(Modifier.padding(padding))
                if (shown.isEmpty()) {
                    EmptyBoard(view, Modifier.padding(padding))
                    return@Scaffold
                }
                val inTrash = view == BoardView.Trash
                val pinned = shown.filter { it.note.isPinned }
                // The trash hides the pin, so it shows no Pinned and Others sections.
                val showGroups = !inTrash && pinned.isNotEmpty()
                val canSwipe = { card: BoardCard -> !inTrash && !card.note.isArchived }
                val archive = { card: BoardCard ->
                    appScope.launch { repository.setArchived(card.note.id, true, deviceId) }
                    Unit
                }
                val extras = CardExtras(
                    localDeviceId = deviceId,
                    onConflict = { card -> onConflict(card.note.id) },
                    onRestore = { card ->
                        appScope.launch { repository.restoreFromTrash(card.note.id, deviceId) }
                        Unit
                    },
                )
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(if (state.grid) 2 else 1),
                    modifier = Modifier.fillMaxSize().padding(padding).testTag(BOARD_GRID_TAG),
                    state = gridState,
                    // 96dp under the last card keeps it clear of the create button.
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 96.dp),
                    verticalItemSpacing = 8.dp,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showGroups) {
                        heading("Pinned")
                        cardItems(pinned, state.grid, false, canSwipe, archive, onOpen, extras)
                        heading("Others")
                        cardItems(shown.filter { !it.note.isPinned }, state.grid, false, canSwipe, archive, onOpen, extras)
                    } else {
                        cardItems(shown, state.grid, false, canSwipe, archive, onOpen, extras)
                    }
                }
            }
            if (showCreate) CreateMenu(onCreate)
        }
    }

    if (sortSheet) {
        SortSheet(sort = sort, onSort = { state.sort = it }, onDismiss = { sortSheet = false })
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            text = { Text("All notes in Trash will be permanently deleted.", style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    appScope.launch { repository.emptyTrash() }
                }) { Text("Empty trash") }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
}

const val BOARD_EMPTY_TAG = "board-empty"
const val SEARCH_FIELD_TAG = "search-field"
const val INCLUDE_ARCHIVED_TAG = "include-archived"

/** Keep's empty page: a large grey outline icon and one line saying what would show here. */
@Composable
private fun EmptyBoard(view: BoardView, modifier: Modifier) {
    val (icon, text) = when (view) {
        BoardView.Notes -> TracepadIcons.Notes to R.string.board_empty
        BoardView.Reminders -> TracepadIcons.Remind to R.string.board_empty_reminders
        is BoardView.Label -> TracepadIcons.Label to R.string.board_empty_label
        BoardView.Archive -> TracepadIcons.Archive to R.string.board_empty_archive
        BoardView.Trash -> TracepadIcons.Delete to R.string.board_empty_trash
    }
    Box(modifier.fillMaxSize().testTag(BOARD_EMPTY_TAG), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(120.dp), tint = TracepadTheme.extra.emptyIcon)
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(text),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Keep's "PINNED" and "OTHERS": 16dp from the screen's start, 12dp above and 8dp below. The grid's 8dp
 * edge and 8dp item spacing supply part of that, so the heading adds only the rest.
 */
private fun LazyStaggeredGridScope.heading(text: String) {
    item(key = "heading-$text", span = StaggeredGridItemSpan.FullLine) {
        Box(Modifier.padding(start = 8.dp, top = 4.dp)) {
            Text(
                text.uppercase(),
                modifier = Modifier.testTag(headingTag(text)),
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 0.8.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

fun headingTag(text: String) = "board-heading-${text.lowercase()}"

@OptIn(ExperimentalMaterial3Api::class)
internal fun LazyStaggeredGridScope.cardItems(
    cards: List<BoardCard>,
    grid: Boolean,
    markArchived: Boolean,
    canSwipe: (BoardCard) -> Boolean,
    onArchive: (BoardCard) -> Unit,
    onOpen: (BoardCard) -> Unit,
    extras: CardExtras? = null,
) {
    items(cards, key = { it.note.id }) { card ->
        val onConflict = extras?.let { { it.onConflict(card) } }
        val trashEdited = extras?.let { e ->
            card.editedAfterTrashBy?.let { editedAfterTrashText(it, card.editedAfterTrashByName, e.localDeviceId) }
        }
        val onRestore = extras?.let { { it.onRestore(card) } }
        if (canSwipe(card)) {
            val swipe = rememberSwipeToDismissBoxState()
            // Nothing shows behind the card; it fades as it moves away.
            SwipeToDismissBox(
                state = swipe,
                backgroundContent = {},
                onDismiss = { onArchive(card) },
            ) {
                NoteCard(
                    card, grid, onClick = { onOpen(card) }, markArchived = markArchived,
                    onConflict = onConflict, trashEdited = trashEdited, onRestore = onRestore,
                    modifier = Modifier.graphicsLayer {
                        val moved = runCatching { swipe.requireOffset() }.getOrDefault(0f)
                        alpha = swipeAlpha(moved, size.width)
                    },
                )
            }
        } else {
            NoteCard(
                card, grid, onClick = { onOpen(card) }, markArchived = markArchived,
                onConflict = onConflict, trashEdited = trashEdited, onRestore = onRestore,
            )
        }
    }
}

/** What a board card offers besides opening: the conflict badge and the trash card's Restore?. */
internal class CardExtras(
    val localDeviceId: String,
    val onConflict: (BoardCard) -> Unit,
    val onRestore: (BoardCard) -> Unit,
)

/** A swiped card's opacity: fully shown at rest, gone once it has moved its own width. */
internal fun swipeAlpha(offset: Float, width: Float): Float =
    if (width <= 0f) 1f else (1f - abs(offset) / width).coerceIn(0f, 1f)

/**
 * Keep's side menu: the app name, Notes and Reminders, the Labels group, Archive and Trash, then Settings.
 * The whole list scrolls, so Archive and Trash stay reachable with many labels. Back closes it.
 */
@Composable
private fun SideMenu(
    drawer: DrawerState,
    view: BoardView,
    labels: List<LabelEntity>,
    onSelect: (BoardView) -> Unit,
    onEditLabels: (focusNewLabel: Boolean) -> Unit,
    onSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalDrawerSheet(drawerState = drawer, drawerContainerColor = colors.surfaceContainerLow) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            val appName = stringResource(R.string.app_name)
            Row(
                Modifier.semantics(mergeDescendants = true) { contentDescription = appName }
                    .testTag(DRAWER_LOGO_TAG)
                    .padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LogoMark(32.dp, Modifier.testTag(DRAWER_LOGO_MARK_TAG))
                Spacer(Modifier.width(12.dp))
                LogoWordmark(20.dp, Modifier.testTag(DRAWER_LOGO_WORDMARK_TAG))
            }
            DrawerEntry("Notes", "notes", TracepadIcons.Notes, view == BoardView.Notes) { onSelect(BoardView.Notes) }
            DrawerEntry("Reminders", "reminders", TracepadIcons.Remind, view == BoardView.Reminders) {
                onSelect(BoardView.Reminders)
            }
            DrawerDivider()
            Row(
                Modifier.fillMaxWidth().height(48.dp).padding(start = 28.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Labels",
                    modifier = Modifier.weight(1f).testTag("drawer-labels"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
                TextButton(onClick = { onEditLabels(false) }, modifier = Modifier.testTag("drawer-edit-labels")) {
                    Text("Edit", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                }
            }
            labels.forEach { label ->
                val labelView = BoardView.Label(label.id)
                DrawerEntry(label.name, "label-${label.id}", TracepadIcons.Label, view == labelView) { onSelect(labelView) }
            }
            DrawerEntry("Create new label", "create-label", TracepadIcons.Add, false) { onEditLabels(true) }
            DrawerDivider()
            DrawerEntry("Archive", "archive", TracepadIcons.Archive, view == BoardView.Archive) { onSelect(BoardView.Archive) }
            DrawerEntry("Trash", "trash", TracepadIcons.Delete, view == BoardView.Trash) { onSelect(BoardView.Trash) }
            DrawerDivider()
            DrawerEntry("Settings", "settings", TracepadIcons.Settings, false, onSettings)
        }
    }
}

@Composable
private fun DrawerDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** A 56dp pill: Keep's yellow fill when selected, otherwise no fill and a grey icon. */
@Composable
private fun DrawerEntry(label: String, tag: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    NavigationDrawerItem(
        label = {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp)) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp).height(56.dp).testTag("drawer-$tag"),
        shape = CircleShape,
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = colors.secondaryContainer,
            unselectedContainerColor = Color.Transparent,
            selectedIconColor = colors.onSecondaryContainer,
            selectedTextColor = colors.onSecondaryContainer,
            unselectedIconColor = colors.onSurfaceVariant,
            unselectedTextColor = colors.onSurface,
        ),
    )
}
