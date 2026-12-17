package com.tracepad.ui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tracepad.domain.BoardSort
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

const val HOME_SEARCH_BAR_TAG = "home-search-bar"
const val SORT_SHEET_TAG = "sort-sheet"
const val SEARCH_HINT = "Search your notes"
const val PAGE_TOP_BAR_TAG = "page-top-bar"
const val PAGE_TITLE_TAG = "page-title"

/** 8dp above the bar plus the bar itself: how far the row slides up when the board scrolls down. */
private val HOME_ROW_HEIGHT = 64.dp

/**
 * The Notes page's top row, as in Keep: the menu button, then the filled search bar holding the grid
 * or list toggle and Sort. Scrolling the board down slides the row up under the status bar, and any
 * scroll up brings it back ([scrollBehavior] is an enter-always behavior).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeTopBar(
    scrollBehavior: TopAppBarScrollBehavior,
    grid: Boolean,
    onMenu: () -> Unit,
    onSearch: () -> Unit,
    onToggleGrid: () -> Unit,
    onSort: () -> Unit,
    /** The sync icon and the account button, after Sort. */
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val bar = scrollBehavior.state
    val limit = with(LocalDensity.current) { -HOME_ROW_HEIGHT.toPx() }
    LaunchedEffect(limit) { bar.heightOffsetLimit = limit }

    Column(Modifier.background(colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // Lays the row out at its full height, then reports only what is still showing.
        Layout(
            content = {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).height(56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onMenu) {
                        Icon(TracepadIcons.Menu, contentDescription = "Main menu", tint = colors.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(4.dp))
                    Row(
                        Modifier.weight(1f).padding(end = 16.dp).height(56.dp).clip(CircleShape)
                            .background(colors.surfaceVariant).clickable(onClick = onSearch)
                            .testTag(HOME_SEARCH_BAR_TAG),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            SEARCH_HINT,
                            modifier = Modifier.weight(1f).padding(start = 20.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                        IconButton(onClick = onToggleGrid) {
                            if (grid) {
                                Icon(TracepadIcons.List, contentDescription = "List view", tint = colors.onSurfaceVariant)
                            } else {
                                Icon(TracepadIcons.Grid, contentDescription = "Grid view", tint = colors.onSurfaceVariant)
                            }
                        }
                        IconButton(onClick = onSort) {
                            Icon(TracepadIcons.SwapVert, contentDescription = "Sort", tint = colors.onSurfaceVariant)
                        }
                        trailing()
                        Spacer(Modifier.width(4.dp))
                    }
                }
            },
            modifier = Modifier.clipToBounds(),
        ) { measurables, constraints ->
            val row = measurables.single().measure(constraints.copy(minHeight = 0))
            val offset = bar.heightOffset.roundToInt().coerceIn(-row.height, 0)
            layout(row.width, row.height + offset) { row.place(0, offset) }
        }
    }
}

/**
 * Keep's plain top bar for Reminders, a label, Archive and Trash: 64dp, surface-colored and flat, turning
 * surfaceContainer once the board scrolls under it ([scrollBehavior] is a pinned behavior). The menu button,
 * the page name, then Search (only when [onSearch] is set), the grid or list toggle and Sort.
 * [onEmptyTrash] adds Trash's ⋮ menu; its one item shows only when [canEmptyTrash].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    grid: Boolean,
    onMenu: () -> Unit,
    onToggleGrid: () -> Unit,
    onSort: () -> Unit,
    onSearch: (() -> Unit)? = null,
    onEmptyTrash: (() -> Unit)? = null,
    canEmptyTrash: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val tint = colors.onSurfaceVariant
    TopAppBar(
        title = {
            Text(
                title,
                modifier = Modifier.testTag(PAGE_TITLE_TAG),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = Modifier.testTag(PAGE_TOP_BAR_TAG),
        navigationIcon = {
            IconButton(onClick = onMenu) {
                Icon(TracepadIcons.Menu, contentDescription = "Main menu", tint = tint)
            }
        },
        actions = {
            if (onSearch != null) {
                IconButton(onClick = onSearch) {
                    Icon(TracepadIcons.Search, contentDescription = "Search", tint = tint)
                }
            }
            IconButton(onClick = onToggleGrid) {
                if (grid) {
                    Icon(TracepadIcons.List, contentDescription = "List view", tint = tint)
                } else {
                    Icon(TracepadIcons.Grid, contentDescription = "Grid view", tint = tint)
                }
            }
            IconButton(onClick = onSort) {
                Icon(TracepadIcons.SwapVert, contentDescription = "Sort", tint = tint)
            }
            if (onEmptyTrash != null) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    // An empty trash has nothing to offer, so the menu doesn't open as an empty box.
                    IconButton(onClick = { menu = canEmptyTrash }) {
                        Icon(TracepadIcons.More, contentDescription = "More options", tint = tint)
                    }
                    DropdownMenu(
                        expanded = menu && canEmptyTrash,
                        onDismissRequest = { menu = false },
                        containerColor = colors.surface,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Empty trash", style = MaterialTheme.typography.bodyLarge) },
                            onClick = {
                                menu = false
                                onEmptyTrash()
                            },
                        )
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.surface,
            scrolledContainerColor = colors.surfaceContainer,
        ),
        scrollBehavior = scrollBehavior,
    )
}

/** Keep's Sort sheet. Choosing a sort applies it and closes the sheet. Pinned notes stay on top in both. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SortSheet(sort: BoardSort, onSort: (BoardSort) -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun choose(next: BoardSort) {
        onSort(next)
        scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(SORT_SHEET_TAG),
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.surfaceContainerLow,
        tonalElevation = 0.dp,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Text(
            "Sort by",
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            color = colors.onSurfaceVariant,
        )
        SortRow("Recently edited", sort == BoardSort.EDITED) { choose(BoardSort.EDITED) }
        SortRow("Newest created", sort == BoardSort.CREATED) { choose(BoardSort.CREATED) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SortRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(56.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
        if (selected) {
            Icon(TracepadIcons.Check, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.primary)
        }
    }
}
