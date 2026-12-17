package com.tracepad.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.NoteHistory
import com.tracepad.ui.TracepadExtraColors
import com.tracepad.ui.TracepadTheme
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.ui.ReadOnlyNote
import com.tracepad.ui.TracepadIcons

const val HISTORY_TAG = "history"
const val COMPARE_TAG = "compare"
const val COMPARE_OLDER_TAG = "compare-older"
const val COMPARE_NEWER_TAG = "compare-newer"

fun timelineEntryTag(id: String) = "history-entry-$id"

/** Added text green, removed text red, in the theme's shades. */
fun addedStyle(extra: TracepadExtraColors) = SpanStyle(color = extra.addedText, background = extra.addedFill)

fun removedStyle(extra: TracepadExtraColors) = SpanStyle(color = extra.removedText, background = extra.removedFill)

fun diffText(pieces: List<DiffPiece>, extra: TracepadExtraColors): AnnotatedString = buildAnnotatedString {
    val added = addedStyle(extra)
    val removed = removedStyle(extra)
    for (piece in pieces) {
        when (piece.mark) {
            DiffMark.SAME -> append(piece.text)
            DiffMark.ADDED -> withStyle(added) { append(piece.text) }
            DiffMark.REMOVED -> withStyle(removed) { append(piece.text) }
        }
    }
}

/**
 * A note's history: versions and small entries mixed, newest first, each with a time and a device.
 * Tap a version to read it; old versions can't be edited. "Compare" picks two versions to see side by side.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(repository: NoteRepository, deviceId: String, noteId: String, onBack: () -> Unit) {
    val history by produceState<NoteHistory?>(null, noteId) { value = repository.listNoteHistory(noteId) }
    var openedId by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var comparing by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = openedId != null || picking) {
        when {
            comparing -> comparing = false
            openedId != null -> openedId = null
            else -> {
                picking = false
                picked = emptyList()
            }
        }
    }

    val loaded = history ?: return Box(Modifier.fillMaxSize())
    val versions = loaded.versions.associateBy { it.id }
    val opened = openedId?.let(versions::get)
    val pair = picked.mapNotNull(versions::get).takeIf { comparing && it.size == 2 }

    val title = when {
        pair != null -> "Compare"
        opened != null -> "Old version"
        else -> "History"
    }
    val back: () -> Unit = {
        when {
            pair != null -> comparing = false
            opened != null -> openedId = null
            else -> onBack()
        }
    }

    Scaffold(
        modifier = Modifier.testTag(HISTORY_TAG),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(TracepadIcons.Back, contentDescription = "Back") }
                },
                actions = {
                    if (pair == null && opened == null && loaded.versions.size >= 2) {
                        TextButton(onClick = {
                            picking = !picking
                            picked = emptyList()
                        }) { Text(if (picking) "Cancel" else "Compare") }
                    }
                },
            )
        },
        bottomBar = {
            if (picking && pair == null && opened == null) {
                BottomAppBar {
                    Text(
                        "Pick two versions",
                        modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                    )
                    Button(
                        onClick = { comparing = true },
                        enabled = picked.size == 2,
                        modifier = Modifier.padding(end = 16.dp),
                    ) { Text("Compare selected") }
                }
            }
        },
    ) { padding ->
        when {
            pair != null -> {
                val (older, newer) = orderVersions(pair[0], pair[1])
                CompareView(older, newer, Modifier.padding(padding))
            }
            opened != null -> ReadOnlyNote(opened, Modifier.padding(padding))
            else -> Timeline(
                entries = mergeTimeline(loaded.versions, loaded.events),
                localDeviceId = deviceId,
                picking = picking,
                picked = picked,
                modifier = Modifier.padding(padding),
                onVersion = { version ->
                    if (picking) {
                        picked = when {
                            version.id in picked -> picked - version.id
                            picked.size < 2 -> picked + version.id
                            else -> picked
                        }
                    } else {
                        openedId = version.id
                    }
                },
            )
        }
    }
}

@Composable
private fun Timeline(
    entries: List<TimelineEntry>,
    localDeviceId: String,
    picking: Boolean,
    picked: List<String>,
    modifier: Modifier,
    onVersion: (NoteVersionEntity) -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(entries, key = { it.id }) { entry ->
            val meta = "${formatHistoryTime(entry.at)} · ${deviceLabel(entry.deviceId, localDeviceId)}"
            when (entry) {
                is TimelineEntry.Version -> Card(
                    onClick = { onVersion(entry.version) },
                    modifier = Modifier.fillMaxWidth().testTag(timelineEntryTag(entry.id)),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (picking) {
                            val preview = versionPreview(entry.version)
                            Checkbox(
                                checked = entry.id in picked,
                                onCheckedChange = null,
                                modifier = Modifier.semantics { contentDescription = "Select $preview" },
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(versionPreview(entry.version), style = MaterialTheme.typography.bodyLarge)
                            Text(meta, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                is TimelineEntry.Event -> Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag(timelineEntryTag(entry.id)),
                ) {
                    Text(historyEventLabel(entry.event.type), style = MaterialTheme.typography.bodyMedium)
                    Text(meta, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/** Older on the left with removed text in red, newer on the right with added text in green. */
@Composable
private fun CompareView(older: NoteVersionEntity, newer: NoteVersionEntity, modifier: Modifier) {
    val diff = compareVersions(older, newer)
    Row(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp).testTag(COMPARE_TAG),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ComparePane("Older", older, diff.title.older, diff.body.older, Modifier.weight(1f).testTag(COMPARE_OLDER_TAG))
        ComparePane("Newer", newer, diff.title.newer, diff.body.newer, Modifier.weight(1f).testTag(COMPARE_NEWER_TAG))
    }
}

@Composable
private fun ComparePane(
    heading: String,
    version: NoteVersionEntity,
    title: List<DiffPiece>,
    body: List<DiffPiece>,
    modifier: Modifier,
) {
    Column(modifier) {
        Text(heading, style = MaterialTheme.typography.labelLarge)
        Text(formatHistoryTime(version.createdAt), style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(8.dp))
        if (title.isNotEmpty()) Text(diffText(title, TracepadTheme.extra), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(diffText(body, TracepadTheme.extra), style = MaterialTheme.typography.bodyMedium)
    }
}
