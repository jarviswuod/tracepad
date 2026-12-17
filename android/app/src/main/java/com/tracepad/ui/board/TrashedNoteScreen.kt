package com.tracepad.ui.board

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.ListedNote
import com.tracepad.data.local.NoteRepository
import com.tracepad.ui.ReadOnlyNote
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.TracepadTheme
import com.tracepad.ui.noteSurface
import com.tracepad.ui.editor.BarButton
import com.tracepad.ui.editor.EditorSheet
import com.tracepad.ui.editor.SheetRow
import com.tracepad.ui.editor.editedLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

const val TRASHED_NOTE_TAG = "trashed-note"
const val TRASHED_NOTE_TOP_BAR_TAG = "trashed-note-top-bar"
const val TRASHED_NOTE_BOTTOM_BAR_TAG = "trashed-note-bottom-bar"
const val TRASHED_NOTE_MORE_SHEET_TAG = "trashed-note-more-sheet"

const val CANT_EDIT_IN_TRASH = "Can't edit in Trash"

/** What a trashed note shows: its text, which items are ticked, and its label names. */
private data class TrashedNote(val listed: ListedNote, val ticked: Set<String>, val labels: List<String>)

/**
 * A note in the trash, laid out like the editor in the note's color, but read-only: Back on top, More at the
 * bottom with Restore and Delete forever. Tapping the text says it can't be edited.
 */
@Composable
fun TrashedNoteScreen(
    repository: NoteRepository,
    appScope: CoroutineScope,
    deviceId: String,
    noteId: String,
    onDone: () -> Unit,
) {
    val loaded by produceState<TrashedNote?>(null, noteId) {
        val listed = repository.getListedNote(noteId) ?: return@produceState
        val labelIds = repository.listActiveLabelIds(noteId)
        val labels = repository.listLabels().filter { it.id in labelIds }.map { it.name }
        value = TrashedNote(listed, repository.listTickedItemIds(noteId), labels)
    }
    var moreSheet by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val background = noteSurface(loaded?.listed?.note?.color, TracepadTheme.isDark)

    Scaffold(
        modifier = Modifier.testTag(TRASHED_NOTE_TAG),
        containerColor = background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .height(64.dp)
                    .padding(start = 4.dp, end = 8.dp)
                    .testTag(TRASHED_NOTE_TOP_BAR_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDone) {
                    Icon(
                        TracepadIcons.Back,
                        contentDescription = "Back",
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        bottomBar = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(56.dp)
                    .padding(horizontal = 8.dp)
                    .testTag(TRASHED_NOTE_BOTTOM_BAR_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                BarButton(TracepadIcons.More, "More options", CircleShape, { moreSheet = true }, width = 56.dp)
            }
        },
    ) { padding ->
        val note = loaded ?: return@Scaffold
        ReadOnlyNote(
            note.listed.version,
            Modifier.padding(padding),
            ticked = note.ticked,
            labels = note.labels,
            onTap = {
                // One message at a time, however often the text is tapped.
                if (snackbar.currentSnackbarData == null) {
                    scope.launch { snackbar.showSnackbar(CANT_EDIT_IN_TRASH, duration = SnackbarDuration.Short) }
                }
            },
        )
    }

    if (moreSheet) {
        val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
        val edited = loaded?.listed?.note?.updatedAt?.let {
            editedLabel(it, Instant.now(), ZoneId.systemDefault(), is24Hour)
        }
        EditorSheet(background, TRASHED_NOTE_MORE_SHEET_TAG, onDismiss = { moreSheet = false }) { close ->
            if (edited != null) {
                Text(
                    edited,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SheetRow(TracepadIcons.Restore, "Restore", onClick = {
                close {
                    appScope.launch { repository.restoreFromTrash(noteId, deviceId) }
                    onDone()
                }
            })
            SheetRow(TracepadIcons.DeleteForever, "Delete forever", onClick = { close { confirmDelete = true } })
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text("Delete this note forever?", style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    appScope.launch { repository.deleteNoteForever(noteId) }
                    onDone()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
