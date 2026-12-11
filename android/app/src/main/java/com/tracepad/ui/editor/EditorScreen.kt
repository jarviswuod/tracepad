package com.tracepad.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.OpenedNote
import com.tracepad.domain.ChecklistItem
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.board.cardColor
import kotlinx.coroutines.CoroutineScope

const val EDITOR_TAG = "editor"
const val EDITOR_TITLE_TAG = "editor-title"
const val EDITOR_BODY_TAG = "editor-body"
const val EDITOR_LABELS_TAG = "editor-labels"

fun checklistItemTag(itemId: String) = "checklist-item-$itemId"

fun checklistTickTag(itemId: String) = "checklist-tick-$itemId"

/**
 * The full editor. Leaving (back, or the arrow) cuts one version if the text changed.
 * A draft is saved 5 seconds after the last keystroke, and right away when the app goes to the background.
 * Pin, color, labels and ticks change the note without a version. Archive leaves the note, like trash.
 * A new note opens with the cursor in its body, or in its first item when [startAsChecklist] is set.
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
    onArchive: (EditorController) -> Unit,
    startAsChecklist: Boolean = false,
) {
    val opened by produceState<OpenedNote?>(null, noteId) { value = repository.openNote(noteId, deviceId) }
    val loaded = opened ?: return Box(Modifier.fillMaxSize())
    val controller = remember(noteId) {
        EditorController(repository, appScope, noteId, deviceId, loaded, draftDebounceMs, startAsChecklist = startAsChecklist)
    }
    // A new note: the body, or a new checklist's first item, takes the cursor and the keyboard comes up.
    val startFocus = remember(controller) { FocusRequester() }
    val focusItemId = remember(controller) {
        if (controller.opensBlank && controller.isChecklist) controller.shownItems.firstOrNull()?.id else null
    }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(controller) {
        if (controller.opensBlank) {
            startFocus.requestFocus()
            keyboard?.show()
        }
    }
    val labels by produceState(emptyList<LabelEntity>()) {
        repository.boardChanges().collect { value = repository.listLabels() }
    }
    var menu by remember { mutableStateOf(false) }
    var colorDialog by remember { mutableStateOf(false) }
    var labelDialog by remember { mutableStateOf(false) }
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
    val background = cardColor(controller.note?.color) ?: MaterialTheme.colorScheme.surface
    val pinned = controller.note?.isPinned == true

    Scaffold(
        modifier = Modifier
            .testTag(EDITOR_TAG)
            .onPreviewKeyEvent { event ->
                val save = event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S
                if (save) controller.saveNow()
                save
            },
        containerColor = background,
        topBar = {
            TopAppBar(
                title = {},
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background),
                navigationIcon = {
                    IconButton(onClick = leave) { Icon(TracepadIcons.Back, contentDescription = "Back") }
                },
                actions = {
                    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        SavingDot(controller.dotState)
                    }
                    IconButton(onClick = { controller.togglePin() }) {
                        if (pinned) {
                            Icon(TracepadIcons.PinFilled, contentDescription = "Unpin note")
                        } else {
                            Icon(TracepadIcons.Pin, contentDescription = "Pin note")
                        }
                    }
                    IconButton(onClick = { onArchive(controller) }) {
                        if (controller.isArchived) {
                            Icon(TracepadIcons.Unarchive, contentDescription = "Unarchive")
                        } else {
                            Icon(TracepadIcons.Archive, contentDescription = "Archive")
                        }
                    }
                    if (controller.exists) {
                        IconButton(onClick = { onHistory(controller) }) {
                            Icon(TracepadIcons.History, contentDescription = "Version history")
                        }
                    }
                    IconButton(onClick = { onTrash(controller) }) {
                        Icon(TracepadIcons.Delete, contentDescription = "Move to trash")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(TracepadIcons.More, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Color") },
                                leadingIcon = { Icon(TracepadIcons.Colors, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    colorDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Labels") },
                                leadingIcon = { Icon(TracepadIcons.Label, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    labelDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (controller.isChecklist) "Hide checkboxes" else "Show checkboxes") },
                                leadingIcon = {
                                    Icon(
                                        if (controller.isChecklist) TracepadIcons.ChecklistOff else TracepadIcons.ChecklistOn,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    menu = false
                                    controller.convert()
                                },
                            )
                        }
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
                style = MaterialTheme.typography.titleLarge,
            )
            if (controller.isChecklist) {
                Checklist(controller, focusItemId, startFocus)
            } else {
                NoteField(
                    value = controller.body,
                    onValueChange = controller::updateBody,
                    placeholder = "Note",
                    tag = EDITOR_BODY_TAG,
                    style = MaterialTheme.typography.bodyLarge,
                    focusRequester = startFocus.takeIf { controller.opensBlank && focusItemId == null },
                )
            }
            val chips = labels.filter { it.id in controller.labelIds }
            if (chips.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(16.dp).testTag(EDITOR_LABELS_TAG),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chips.forEach { label ->
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(label.name, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }

    if (colorDialog) {
        ColorDialog(
            selected = controller.note?.color,
            onPick = { controller.setColor(it) },
            onDismiss = { colorDialog = false },
        )
    }
    if (labelDialog) {
        LabelNoteDialog(
            labels = labels,
            checked = controller.labelIds,
            onToggle = { id, on -> controller.setLabel(id, on) },
            onCreate = { controller.createLabel(it) },
            onDismiss = { labelDialog = false },
        )
    }
}

/** Items with a tick box. Ticked items are struck through and sit at the bottom. */
@Composable
private fun Checklist(controller: EditorController, focusItemId: String?, focus: FocusRequester) {
    val shown = controller.shownItems
    val ticked = controller.ticked
    shown.forEach { item ->
        ChecklistRow(
            item = item,
            done = item.id in ticked,
            onTick = { controller.setTicked(item.id, it) },
            onText = { controller.updateItem(item.id, it) },
            onUp = { controller.moveItem(item.id, -1) },
            onDown = { controller.moveItem(item.id, 1) },
            onRemove = { controller.removeItem(item.id) },
            focusRequester = focus.takeIf { item.id == focusItemId },
        )
    }
    TextButton(onClick = { controller.addItem() }, modifier = Modifier.padding(horizontal = 8.dp)) {
        Icon(TracepadIcons.Add, contentDescription = null)
        Text("List item", Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ChecklistRow(
    item: ChecklistItem,
    done: Boolean,
    onTick: (Boolean) -> Unit,
    onText: (String) -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
    focusRequester: FocusRequester?,
) {
    val name = item.text.ifEmpty { "item" }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = done,
            onCheckedChange = onTick,
            modifier = Modifier.testTag(checklistTickTag(item.id)).semantics { contentDescription = "Tick $name" },
        )
        Box(Modifier.weight(1f)) {
            NoteField(
                value = item.text,
                onValueChange = onText,
                placeholder = "List item",
                tag = checklistItemTag(item.id),
                style = MaterialTheme.typography.bodyLarge.let {
                    if (done) it.copy(textDecoration = TextDecoration.LineThrough) else it
                },
                focusRequester = focusRequester,
            )
        }
        IconButton(onClick = onUp) { Icon(TracepadIcons.ArrowUp, contentDescription = "Move $name up") }
        IconButton(onClick = onDown) { Icon(TracepadIcons.ArrowDown, contentDescription = "Move $name down") }
        IconButton(onClick = onRemove) { Icon(TracepadIcons.Close, contentDescription = "Remove $name") }
    }
}

@Composable
private fun NoteField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    tag: String,
    style: TextStyle,
    focusRequester: FocusRequester? = null,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().testTag(tag).let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
        placeholder = { Text(placeholder) },
        textStyle = style,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
