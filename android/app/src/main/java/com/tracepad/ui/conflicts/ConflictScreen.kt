package com.tracepad.ui.conflicts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.ConflictCompare
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.history.DiffPiece
import com.tracepad.ui.history.compareVersions
import com.tracepad.ui.TracepadTheme
import com.tracepad.ui.history.diffText
import com.tracepad.ui.history.formatHistoryTime
import kotlinx.coroutines.launch

const val CONFLICT_TAG = "conflict"
const val CONFLICT_OUTGOING_TAG = "conflict-outgoing"
const val CONFLICT_INCOMING_TAG = "conflict-incoming"
const val KEEP_OUTGOING_TAG = "keep-outgoing"
const val KEEP_INCOMING_TAG = "keep-incoming"
const val DECIDE_LATER_TAG = "decide-later"

private sealed interface Loaded {
    data object Loading : Loaded

    data object None : Loaded

    data class Found(val compare: ConflictCompare) : Loaded
}

/**
 * The conflict compare screen, as on the web. Outgoing is the merged edit, current now, with the words it would
 * lose in red. Incoming is the later edit, with the words it would bring in green. Picking one makes it current
 * on every device; the other stays in history. "Decide later" changes nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictScreen(repository: NoteRepository, deviceId: String, noteId: String, onDone: () -> Unit) {
    val loaded by produceState<Loaded>(Loaded.Loading, noteId) {
        value = repository.getOpenConflict(noteId)?.let { Loaded.Found(it) } ?: Loaded.None
    }
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    BackHandler(onBack = onDone)

    Scaffold(
        modifier = Modifier.testTag(CONFLICT_TAG),
        topBar = {
            TopAppBar(
                title = { Text("Compare versions") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(TracepadIcons.Back, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val state = loaded) {
                Loaded.Loading -> Text("Loading conflict")
                Loaded.None -> {
                    Text("No conflict to compare")
                    TextButton(onClick = onDone) { Text("Back to notes") }
                }
                is Loaded.Found -> {
                    val (conflict, _, merged, conflicting) = state.compare
                    val diff = compareVersions(merged, conflicting)
                    fun pick(version: NoteVersionEntity) {
                        if (picking) return
                        picking = true
                        scope.launch {
                            try {
                                repository.pickConflictVersion(conflict.id, version.id, deviceId)
                                onDone()
                            } finally {
                                picking = false
                            }
                        }
                    }
                    Text(
                        "This note was edited on two devices while offline. The first edit to sync is shown now. " +
                            "Pick the one to keep. The other stays in history.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Pane(
                        heading = "Outgoing (shown now)",
                        version = merged,
                        title = diff.title.older,
                        body = diff.body.older,
                        tag = CONFLICT_OUTGOING_TAG,
                    ) {
                        Button(onClick = { pick(merged) }, enabled = !picking, modifier = Modifier.testTag(KEEP_OUTGOING_TAG)) {
                            Text("Keep outgoing")
                        }
                    }
                    Pane(
                        heading = "Incoming",
                        version = conflicting,
                        title = diff.title.newer,
                        body = diff.body.newer,
                        tag = CONFLICT_INCOMING_TAG,
                    ) {
                        Button(onClick = { pick(conflicting) }, enabled = !picking, modifier = Modifier.testTag(KEEP_INCOMING_TAG)) {
                            Text("Keep incoming")
                        }
                    }
                    TextButton(onClick = onDone, modifier = Modifier.testTag(DECIDE_LATER_TAG)) { Text("Decide later") }
                }
            }
        }
    }
}

@Composable
private fun Pane(
    heading: String,
    version: NoteVersionEntity,
    title: List<DiffPiece>,
    body: List<DiffPiece>,
    tag: String,
    action: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, TracepadTheme.extra.cardBorder),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(heading, style = MaterialTheme.typography.labelLarge)
            Text(formatHistoryTime(version.createdAt), style = MaterialTheme.typography.labelSmall)
            if (title.isNotEmpty()) Text(diffText(title, TracepadTheme.extra), style = MaterialTheme.typography.titleMedium)
            Text(diffText(body, TracepadTheme.extra), style = MaterialTheme.typography.bodyMedium)
            action()
        }
    }
}
