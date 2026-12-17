package com.tracepad.ui.board

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.BoardCard
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.NoteRepository
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

const val SEARCH_SCREEN_TAG = "search-screen"

/**
 * Keep's search screen, opened from the Notes search bar or a label page's Search icon. It covers the board in white. Results use
 * the board's grid or list setting, with no Pinned or Others headings. The words and the archived
 * switch live in [state], so they survive rotation and opening a note. Back closes it and clears both.
 */
@Composable
internal fun SearchScreen(
    repository: NoteRepository,
    appScope: CoroutineScope,
    deviceId: String,
    state: BoardUiState,
    snackbar: SnackbarHostState,
    onOpen: (BoardCard) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val query = state.query
    val includeArchived = state.includeArchived
    val sort = state.sort
    // On a label page the search stays inside that label (section 12); from Notes it covers everything.
    val labelId = (state.view as? BoardView.Label)?.labelId
    val results by produceState<List<BoardCard>?>(null, query, includeArchived, sort, labelId) {
        if (query.isBlank()) {
            value = emptyList()
            return@produceState
        }
        repository.boardChanges().collect { value = repository.searchBoard(query, includeArchived, labelId, sort) }
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Focus once per opening, not again on coming back from a note.
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focused) {
            focus.requestFocus()
            keyboard?.show()
            focused = true
        }
    }
    BackHandler { state.closeSearch() }

    Scaffold(
        modifier = Modifier.testTag(SEARCH_SCREEN_TAG),
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = { state.closeSearch() }) {
                    Icon(TracepadIcons.Back, contentDescription = "Back", tint = colors.onSurfaceVariant)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { state.query = it },
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp)
                        .focusRequester(focus).testTag(SEARCH_FIELD_TAG),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    decorationBox = { field ->
                        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(SEARCH_HINT, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                            }
                            field()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { state.query = "" }) {
                        Icon(TracepadIcons.Close, contentDescription = "Clear search", tint = colors.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
            HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Include archived",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                )
                Switch(
                    checked = includeArchived,
                    onCheckedChange = { state.includeArchived = it },
                    modifier = Modifier.testTag(INCLUDE_ARCHIVED_TAG),
                )
            }
            val shown = results
            when {
                shown == null || query.isBlank() -> Unit
                shown.isEmpty() -> Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
                    Text("No notes match", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                }
                else -> LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(if (state.grid) 2 else 1),
                    modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(8.dp),
                    verticalItemSpacing = 8.dp,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    cardItems(
                        shown, state.grid, markArchived = true,
                        canSwipe = { !it.note.isArchived },
                        onArchive = { card ->
                            appScope.launch { repository.setArchived(card.note.id, true, deviceId) }
                        },
                        onOpen = onOpen,
                    )
                }
            }
        }
    }
}
