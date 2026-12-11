package com.tracepad.ui.editor

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

const val EDITOR_TAG = "editor"
const val EDITOR_TITLE_TAG = "editor-title"
const val EDITOR_BODY_TAG = "editor-body"
const val EDITOR_LABELS_TAG = "editor-labels"
const val EDITOR_TOP_BAR_TAG = "editor-top-bar"
const val EDITOR_BOTTOM_BAR_TAG = "editor-bottom-bar"
const val EDITOR_ADD_SHEET_TAG = "editor-add-sheet"
const val EDITOR_MORE_SHEET_TAG = "editor-more-sheet"
const val EDITOR_COLOR_SHEET_TAG = "editor-color-sheet"

fun checklistItemTag(itemId: String) = "checklist-item-$itemId"

fun checklistTickTag(itemId: String) = "checklist-tick-$itemId"

/**
 * The full editor, laid out like Keep: Back, Pin and Archive at the top; the title, the body and the label
 * chips in between; Add, Color, the saving dot and More at the bottom, above the keyboard. The whole screen
 * is the note's color.
 *
 * Leaving (back, or the arrow) cuts one version if the text changed.
 * A draft is saved 5 seconds after the last keystroke, and right away when the app goes to the background.
 * Pin, color, labels and ticks change the note without a version. Archive leaves the note, like trash.
 * A new note opens with the cursor in its body, or in its first item when [startAsChecklist] is set.
 */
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
    var addSheet by remember { mutableStateOf(false) }
    var moreSheet by remember { mutableStateOf(false) }
    var colorSheet by remember { mutableStateOf(false) }
    // Label note covers the editor without leaving it, so the controller and its draft stay alive.
    var labelScreen by remember { mutableStateOf(false) }
    // Hoisted so the note keeps its place while Label note covers it.
    val textScroll = rememberScrollState()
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

    if (labelScreen) {
        LabelNoteScreen(
            labels = labels,
            checked = controller.labelIds,
            onToggle = { id, on -> controller.setLabel(id, on) },
            onCreate = { controller.createLabel(it) },
            onBack = { labelScreen = false },
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(background)
            .testTag(EDITOR_TAG)
            .onPreviewKeyEvent { event ->
                val save = event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S
                if (save) controller.saveNow()
                save
            },
    ) {
        EditorTopBar(
            pinned = controller.note?.isPinned == true,
            archived = controller.isArchived,
            onBack = leave,
            onPin = { controller.togglePin() },
            onArchive = { onArchive(controller) },
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(textScroll),
        ) {
            Spacer(Modifier.height(8.dp))
            NoteTextField(
                value = controller.title,
                onValueChange = controller::updateTitle,
                placeholder = "Title",
                tag = EDITOR_TITLE_TAG,
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(4.dp))
            if (controller.isChecklist) {
                Checklist(controller, focusItemId, startFocus)
            } else {
                NoteTextField(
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
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp).testTag(EDITOR_LABELS_TAG),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chips.forEach { label -> LabelChip(label.name, onClick = { labelScreen = true }) }
                }
            }
            // So the end of a long note clears the bottom bar.
            Spacer(Modifier.height(24.dp))
        }
        EditorBottomBar(
            dot = controller.dotState,
            onAdd = { addSheet = true },
            onColor = { colorSheet = true },
            onMore = { moreSheet = true },
        )
    }

    if (addSheet) {
        val checklist = controller.isChecklist
        EditorSheet(background, EDITOR_ADD_SHEET_TAG, onDismiss = { addSheet = false }) { close ->
            SheetRow(
                icon = if (checklist) TracepadIcons.ChecklistOff else TracepadIcons.ChecklistOn,
                text = if (checklist) "Hide checkboxes" else "Show checkboxes",
                onClick = { close { controller.convert() } },
            )
        }
    }
    if (moreSheet) {
        val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
        val edited = controller.note?.updatedAt?.let {
            editedLabel(it, Instant.now(), ZoneId.systemDefault(), is24Hour)
        }
        val exists = controller.exists
        EditorSheet(background, EDITOR_MORE_SHEET_TAG, onDismiss = { moreSheet = false }) { close ->
            if (exists && edited != null) {
                Text(
                    edited,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SheetRow(TracepadIcons.Delete, "Delete", onClick = { close { onTrash(controller) } })
            SheetRow(TracepadIcons.Label, "Labels", onClick = { close { labelScreen = true } })
            if (exists) {
                SheetRow(TracepadIcons.History, "Version history", onClick = { close { onHistory(controller) } })
            }
        }
    }
    if (colorSheet) {
        // The sheet takes the note's color as it changes, and stays open after a pick.
        EditorSheet(background, EDITOR_COLOR_SHEET_TAG, bottomSpace = 24.dp, onDismiss = { colorSheet = false }) {
            ColorSwatches(selected = controller.note?.color, onPick = { controller.setColor(it) })
        }
    }
}

/** Black at 6% on the note's color: the fill of the editor's bar buttons. */
private val BUTTON_FILL = Color.Black.copy(alpha = 0.06f)

/** Black at 8%: the fill of a label chip. */
private val CHIP_FILL = Color.Black.copy(alpha = 0.08f)

/** Back on the left; Pin and Archive on the right. Task 35 adds the reminder bell between them. */
@Composable
private fun EditorTopBar(
    pinned: Boolean,
    archived: Boolean,
    onBack: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(64.dp)
            .padding(start = 4.dp, end = 8.dp)
            .testTag(EDITOR_TOP_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                TracepadIcons.Back,
                contentDescription = "Back",
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.weight(1f))
        BarButton(
            icon = if (pinned) TracepadIcons.PinFilled else TracepadIcons.Pin,
            name = if (pinned) "Unpin note" else "Pin note",
            shape = RoundedCornerShape(12.dp),
            onClick = onPin,
        )
        Spacer(Modifier.width(8.dp))
        BarButton(
            icon = if (archived) TracepadIcons.Unarchive else TracepadIcons.Archive,
            name = if (archived) "Unarchive" else "Archive",
            shape = RoundedCornerShape(12.dp),
            onClick = onArchive,
        )
    }
}

/** Add and Color on the left, the saving dot in the middle, More on the right. Above the keyboard. */
@Composable
private fun EditorBottomBar(dot: SavingDotState, onAdd: () -> Unit, onColor: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .height(56.dp)
            .padding(horizontal = 8.dp)
            .testTag(EDITOR_BOTTOM_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(TracepadIcons.AddBox, "Add", CircleShape, onAdd)
        Spacer(Modifier.width(8.dp))
        BarButton(TracepadIcons.Colors, "Color", CircleShape, onColor)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { SavingDot(dot) }
        BarButton(TracepadIcons.More, "More options", CircleShape, onMore, width = 56.dp)
    }
}

@Composable
private fun BarButton(icon: ImageVector, name: String, shape: Shape, onClick: () -> Unit, width: Dp = 40.dp) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(width = width, height = 40.dp),
        shape = shape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = BUTTON_FILL,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(icon, contentDescription = name, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun LabelChip(name: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp), color = CHIP_FILL) {
        Text(
            name,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The Add, More and Color sheets: the note's color, 28dp top corners, the default drag handle. A row hides the
 * sheet first and then acts. Back or a tap outside closes only the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorSheet(
    color: Color,
    tag: String,
    onDismiss: () -> Unit,
    bottomSpace: Dp = 16.dp,
    content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: (() -> Unit) -> Unit = { then ->
        scope.launch { sheet.hide() }.invokeOnCompletion {
            onDismiss()
            then()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(tag),
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = color,
        tonalElevation = 0.dp,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        content(close)
        Spacer(Modifier.height(bottomSpace))
    }
}

@Composable
private fun SheetRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The title and body: no container, no underline, no focus ring, 16dp from each side. */
@Composable
private fun NoteTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    tag: String,
    style: TextStyle,
    focusRequester: FocusRequester? = null,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .testTag(tag)
            .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style, color = colors.onSurfaceVariant)
                field()
            }
        },
    )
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
