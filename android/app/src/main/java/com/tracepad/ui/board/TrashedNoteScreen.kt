package com.tracepad.ui.board

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.tracepad.data.local.ListedNote
import com.tracepad.data.local.NoteRepository
import com.tracepad.ui.ReadOnlyNote
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

const val TRASHED_NOTE_TAG = "trashed-note"

/** A note in the trash opens read-only, with Restore and Delete forever. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashedNoteScreen(
    repository: NoteRepository,
    appScope: CoroutineScope,
    deviceId: String,
    noteId: String,
    onDone: () -> Unit,
) {
    val listed by produceState<ListedNote?>(null, noteId) { value = repository.getListedNote(noteId) }
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(
        modifier = Modifier.testTag(TRASHED_NOTE_TAG),
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onDone) { Icon(TracepadIcons.Back, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = {
                        appScope.launch { repository.restoreFromTrash(noteId, deviceId) }
                        onDone()
                    }) { Icon(TracepadIcons.Restore, contentDescription = "Restore") }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(TracepadIcons.Delete, contentDescription = "Delete forever")
                    }
                },
            )
        },
    ) { padding ->
        val note = listed ?: return@Scaffold Box(Modifier.fillMaxSize().padding(padding))
        ReadOnlyNote(note.version, Modifier.padding(padding))
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete forever?") },
            text = { Text("This note will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    appScope.launch { repository.deleteNoteForever(noteId) }
                    onDone()
                }) { Text("Delete forever") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
