package com.tracepad.ui.board

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.tracepad.R
import com.tracepad.data.local.BoardCard
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteRepository
import com.tracepad.domain.BoardSort
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

const val BOARD_TAG = "board"
const val BOARD_GRID_TAG = "board-grid"

/** How long the "Undo" snackbar stays after a note is moved to the trash, as on the web. */
const val UNDO_SNACKBAR_MS = 5_000L

/**
 * Which list the board shows, its sort, grid or list, and the search. Kept across screens and rotation.
 * Search follows the page: choosing another view clears the box and turns the archived switch off.
 * On Notes, [searchOpen] says whether the search screen covers the board.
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
    onCreate: () -> Unit,
    onOpen: (BoardCard) -> Unit,
) {
    val view = state.view
    val sort = state.sort
    // Notes searches on its own screen; a label page still searches in the row under its top bar.
    val searchable = view is BoardView.Label
    val query = state.query
    val includeArchived = state.includeArchived
    val searching = searchable && query.isNotBlank()
    val cards by produceState<List<BoardCard>?>(null, view, sort, searching, query, includeArchived) {
        repository.boardChanges().collect {
            value = if (searching) {
                repository.searchBoard(query, includeArchived, (view as? BoardView.Label)?.labelId, sort)
            } else {
                repository.listBoard(view, sort)
            }
        }
    }
    val labels by produceState(emptyList<LabelEntity>()) {
        repository.boardChanges().collect { value = repository.listLabels() }
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val uiScope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var confirmEmpty by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var sortSheet by remember { mutableStateOf(false) }
    var editLabels by remember { mutableStateOf(EditLabels.Closed) }
    // Hoisted so the board keeps its place while the search screen covers it.
    val gridState = rememberLazyStaggeredGridState()
    val homeBar = TopAppBarDefaults.enterAlwaysScrollBehavior()
    LaunchedEffect(view) { homeBar.state.heightOffset = 0f }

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
    if (onNotes && state.searchOpen) {
        SearchScreen(repository, appScope, deviceId, state, snackbar, onOpen)
    } else ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = DRAWER_SCRIM,
        drawerContent = {
            SideMenu(
                drawer = drawer,
                view = view,
                labels = labels,
                onSelect = ::select,
                onEditLabels = { focusNewLabel ->
                    editLabels = if (focusNewLabel) EditLabels.CreateNew else EditLabels.Open
                    uiScope.launch { drawer.close() }
                },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier.testTag(BOARD_TAG)
                .then(if (onNotes) Modifier.nestedScroll(homeBar.nestedScrollConnection) else Modifier),
            topBar = {
                if (onNotes) {
                    HomeTopBar(
                        scrollBehavior = homeBar,
                        grid = state.grid,
                        onMenu = { uiScope.launch { drawer.open() } },
                        onSearch = state::openSearch,
                        onToggleGrid = { state.grid = !state.grid },
                        onSort = { sortSheet = true },
                    )
                } else Column {
                    TopAppBar(
                        title = { Text(viewTitle(view, labels, stringResource(R.string.app_name))) },
                        navigationIcon = {
                            IconButton(onClick = { uiScope.launch { drawer.open() } }) {
                                Icon(TracepadIcons.Menu, contentDescription = "Main menu")
                            }
                        },
                        actions = {
                            if (view == BoardView.Trash && !cards.isNullOrEmpty()) {
                                TextButton(onClick = { confirmEmpty = true }) { Text("Empty trash") }
                            }
                            IconButton(onClick = { state.grid = !state.grid }) {
                                if (state.grid) {
                                    Icon(TracepadIcons.List, contentDescription = "List view")
                                } else {
                                    Icon(TracepadIcons.Grid, contentDescription = "Grid view")
                                }
                            }
                            Box {
                                IconButton(onClick = { sortMenu = true }) {
                                    Icon(TracepadIcons.More, contentDescription = "Sort")
                                }
                                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                    SortItem("Recently edited", sort == BoardSort.EDITED) {
                                        state.sort = BoardSort.EDITED
                                        sortMenu = false
                                    }
                                    SortItem("Newest created", sort == BoardSort.CREATED) {
                                        state.sort = BoardSort.CREATED
                                        sortMenu = false
                                    }
                                }
                            }
                        },
                    )
                    if (searchable) {
                        SearchRow(
                            query = query,
                            onQuery = { state.query = it },
                            includeArchived = includeArchived,
                            onIncludeArchived = { state.includeArchived = it },
                        )
                    }
                }
            },
            floatingActionButton = {
                if (view != BoardView.Archive && view != BoardView.Trash) {
                    FloatingActionButton(onClick = onCreate) {
                        Icon(TracepadIcons.Add, contentDescription = "Create note")
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            val shown = cards ?: return@Scaffold Box(Modifier.padding(padding))
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (searching) "No notes match" else stringResource(R.string.board_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(if (state.grid) 2 else 1),
                modifier = Modifier.fillMaxSize().padding(padding).testTag(BOARD_GRID_TAG),
                state = gridState,
                contentPadding = PaddingValues(8.dp),
                verticalItemSpacing = 8.dp,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showGroups) {
                    heading("Pinned")
                    cardItems(pinned, state.grid, searching, canSwipe, archive, onOpen)
                    heading("Others")
                    cardItems(shown.filter { !it.note.isPinned }, state.grid, searching, canSwipe, archive, onOpen)
                } else {
                    cardItems(shown, state.grid, searching, canSwipe, archive, onOpen)
                }
            }
        }
    }

    if (sortSheet) {
        SortSheet(sort = sort, onSort = { state.sort = it }, onDismiss = { sortSheet = false })
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty trash?") },
            text = { Text("Every note in the trash will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    appScope.launch { repository.emptyTrash() }
                }) { Text("Empty trash") }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
    if (editLabels != EditLabels.Closed) {
        EditLabelsDialog(
            labels = labels,
            focusNewLabel = editLabels == EditLabels.CreateNew,
            onCreate = { repository.createLabel(it) != null },
            onRename = { id, name -> repository.renameLabel(id, name) != null },
            onDelete = { id ->
                if (view == BoardView.Label(id)) state.show(BoardView.Notes)
                appScope.launch { repository.deleteLabel(id, deviceId) }
            },
            runAction = { action -> appScope.launch { action() } },
            onDismiss = { editLabels = EditLabels.Closed },
        )
    }
}

const val SEARCH_FIELD_TAG = "search-field"
const val INCLUDE_ARCHIVED_TAG = "include-archived"

/** The search box and, beside it, the switch that brings archived notes into the results. */
@Composable
private fun SearchRow(query: String, onQuery: (String) -> Unit, includeArchived: Boolean, onIncludeArchived: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text("Search your notes") },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.weight(1f).testTag(SEARCH_FIELD_TAG),
        )
        Text("Include archived", Modifier.padding(start = 8.dp, end = 4.dp), style = MaterialTheme.typography.labelMedium)
        Switch(
            checked = includeArchived,
            onCheckedChange = onIncludeArchived,
            modifier = Modifier.testTag(INCLUDE_ARCHIVED_TAG),
        )
    }
}

private fun LazyStaggeredGridScope.heading(text: String) {
    item(key = "heading-$text", span = StaggeredGridItemSpan.FullLine) {
        Text(
            text.uppercase(),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun LazyStaggeredGridScope.cardItems(
    cards: List<BoardCard>,
    grid: Boolean,
    markArchived: Boolean,
    canSwipe: (BoardCard) -> Boolean,
    onArchive: (BoardCard) -> Unit,
    onOpen: (BoardCard) -> Unit,
) {
    items(cards, key = { it.note.id }) { card ->
        if (canSwipe(card)) {
            val swipe = rememberSwipeToDismissBoxState()
            SwipeToDismissBox(
                state = swipe,
                backgroundContent = {},
                onDismiss = { onArchive(card) },
            ) {
                NoteCard(card, grid, onClick = { onOpen(card) }, markArchived = markArchived)
            }
        } else {
            NoteCard(card, grid, onClick = { onOpen(card) }, markArchived = markArchived)
        }
    }
}

/** Whether Edit labels is showing, and whether it opened from "Create new label" with its field focused. */
private enum class EditLabels { Closed, Open, CreateNew }

private val DRAWER_SCRIM = Color.Black.copy(alpha = 0.32f)

/**
 * Keep's side menu: the app name, Notes and Reminders, the Labels group, then Archive and Trash.
 * The whole list scrolls, so Archive and Trash stay reachable with many labels. Back closes it.
 */
@Composable
private fun SideMenu(
    drawer: DrawerState,
    view: BoardView,
    labels: List<LabelEntity>,
    onSelect: (BoardView) -> Unit,
    onEditLabels: (focusNewLabel: Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalDrawerSheet(drawerState = drawer, drawerContainerColor = colors.surface) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            Text(
                stringResource(R.string.app_name),
                modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 20.dp),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurfaceVariant,
            )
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

@Composable
private fun SortItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
    )
}
