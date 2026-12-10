package com.tracepad.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.OpenedNote
import com.tracepad.domain.checklistItemsToBody
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.CoroutineScope

const val EDITOR_TAG = "editor"
const val EDITOR_TITLE_TAG = "editor-title"
const val EDITOR_BODY_TAG = "editor-body"

/**
 * The full editor. Leaving (back, or the arrow) cuts one version if the text changed.
 * A draft is saved 5 seconds after the last keystroke, and right away when the app goes to the background.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    repository: NoteRepository,
    appScope: CoroutineScope,
    deviceId: String,
    noteId: String,
    draftDebounceMs: Long,
    onLeft: () -> Unit,
    onHistory: (EditorController) -> Unit,
    onTrash: (EditorController) -> Unit,
) {
    val opened by produceState<OpenedNote?>(null, noteId) { value = repository.openNote(noteId, deviceId) }
    val loaded = opened ?: return Box(Modifier.fillMaxSize())
    val controller = remember(noteId) {
        EditorController(repository, appScope, noteId, deviceId, loaded, draftDebounceMs)
    }
    val leave = {
        controller.leave()
        onLeft()
    }
    BackHandler(onBack = leave)

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.flushDraft()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = Modifier
            .testTag(EDITOR_TAG)
            .onPreviewKeyEvent { event ->
                val save = event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S
                if (save) controller.saveNow()
                save
            },
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = leave) { Icon(TracepadIcons.Back, contentDescription = "Back") }
                },
                actions = {
                    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        SavingDot(controller.dotState)
                    }
                    if (loaded.note != null) {
                        IconButton(onClick = { onHistory(controller) }) {
                            Icon(TracepadIcons.History, contentDescription = "Version history")
                        }
                    }
                    IconButton(onClick = { onTrash(controller) }) {
                        Icon(TracepadIcons.Delete, contentDescription = "Move to trash")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .imePadding()
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            NoteField(
                value = controller.title,
                onValueChange = controller::updateTitle,
                placeholder = "Title",
                tag = EDITOR_TITLE_TAG,
                large = true,
            )
            if (controller.isChecklist) {
                Text(
                    checklistItemsToBody(controller.items).orEmpty(),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                NoteField(
                    value = controller.body,
                    onValueChange = controller::updateBody,
                    placeholder = "Note",
                    tag = EDITOR_BODY_TAG,
                    large = false,
                )
            }
        }
    }
}

@Composable
private fun NoteField(value: String, onValueChange: (String) -> Unit, placeholder: String, tag: String, large: Boolean) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        placeholder = { Text(placeholder) },
        textStyle = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
