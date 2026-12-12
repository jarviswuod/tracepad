package com.tracepad.ui.editor

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tracepad.data.local.LabelEntity
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.OpenedNote
import com.tracepad.data.local.OtherDraft
import com.tracepad.domain.NoteKind
import com.tracepad.domain.draftHeading
import com.tracepad.domain.draftPresence
import com.tracepad.domain.normalizeChecklistItems
import com.tracepad.reminders.canScheduleExactAlarms
import com.tracepad.reminders.exactAlarmSettingsIntent
import com.tracepad.sync.OpenNote
import kotlinx.coroutines.delay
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
 * The full editor, laid out like Keep: Back, Pin, Remind me and Archive at the top; the title, the body and the label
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
    /** Sync holds back pulled rows for the note named here, so the text being typed is never replaced. */
    openNote: OpenNote? = null,
) {
    DisposableEffect(noteId, openNote) {
        openNote?.open(noteId)
        onDispose { openNote?.close(noteId) }
    }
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
    // Other devices' drafts arrive with sync. Reading them never touches this note's text.
    val otherDrafts by produceState(emptyList<OtherDraft>(), noteId) {
        repository.draftChanges().collect { value = repository.listOtherDrafts(noteId, deviceId) }
    }
    // "Laptop is editing" turns into "Unsaved draft from Laptop" once the draft stops changing.
    val now by produceState(Instant.now()) {
        while (true) {
            delay(OTHER_DRAFT_TICK_MS)
            value = Instant.now()
        }
    }
    LaunchedEffect(controller) { repository.outboxChanges().collect { controller.refreshPending() } }
    var addSheet by remember { mutableStateOf(false) }
    var moreSheet by remember { mutableStateOf(false) }
    var colorSheet by remember { mutableStateOf(false) }
    var reminderSheet by remember { mutableStateOf(false) }
    var exactAlarmAsk by remember { mutableStateOf(false) }
    val context = LocalContext.current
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
            hasReminder = controller.reminder != null,
            onBack = leave,
            onPin = { controller.togglePin() },
            onRemind = { reminderSheet = true },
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
            otherDrafts.forEach { OtherDraftPanel(it, now) }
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
    if (reminderSheet) {
        ReminderSheet(
            color = background,
            reminder = controller.reminder,
            onSave = { controller.setReminder(it) },
            // Without Alarms & reminders the alarm may be late, so Tracepad asks for it.
            onSaved = { if (!canScheduleExactAlarms(context)) exactAlarmAsk = true },
            onRemove = { controller.removeReminder() },
            onDismiss = { reminderSheet = false },
        )
    }
    if (exactAlarmAsk) {
        ExactAlarmDialog(
            onAllow = {
                exactAlarmAsk = false
                exactAlarmSettingsIntent(context)?.let { runCatching { context.startActivity(it) } }
            },
            onDismiss = { exactAlarmAsk = false },
        )
    }
    if (colorSheet) {
        // The sheet takes the note's color as it changes, and stays open after a pick.
        EditorSheet(background, EDITOR_COLOR_SHEET_TAG, bottomSpace = 24.dp, onDismiss = { colorSheet = false }) {
            ColorSwatches(selected = controller.note?.color, onPick = { controller.setColor(it) })
        }
    }
}

/** How often the heading over another device's draft is checked for "is editing" or "unsaved". */
private const val OTHER_DRAFT_TICK_MS = 5_000L

fun otherDraftTag(deviceId: String) = "other-draft-$deviceId"

private val OTHER_DRAFT_BORDER = Color.Black.copy(alpha = 0.12f)

/** Another device's draft, read-only, under "Laptop is editing". Only that device can make it a version. */
@Composable
private fun OtherDraftPanel(shown: OtherDraft, now: Instant) {
    val draft = shown.draft
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .padding(start = 16.dp, top = 16.dp, end = 16.dp)
            .fillMaxWidth()
            .border(1.dp, OTHER_DRAFT_BORDER, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag(otherDraftTag(draft.deviceId)),
    ) {
        Text(
            draftHeading(draftPresence(draft.updatedAt, now), shown.deviceName),
            style = type.labelLarge,
            color = colors.onSurfaceVariant,
        )
        draft.title?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = type.titleMedium, color = colors.onSurface)
        }
        if (draft.kind == NoteKind.CHECKLIST) {
            normalizeChecklistItems(draft.checklistItems.orEmpty()).forEach { item ->
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TracepadIcons.CheckBoxOutline, contentDescription = null, modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(item.text, style = type.bodyMedium, color = colors.onSurface)
                }
            }
        } else {
            draft.body?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = type.bodyMedium, color = colors.onSurface)
            }
        }
    }
}

/** Black at 6% on the note's color: the fill of the editor's bar buttons. */
private val BUTTON_FILL = Color.Black.copy(alpha = 0.06f)

/** Black at 8%: the fill of a label chip. */
private val CHIP_FILL = Color.Black.copy(alpha = 0.08f)

/** Back on the left; Pin, the reminder bell and Archive on the right. */
@Composable
private fun EditorTopBar(
    pinned: Boolean,
    archived: Boolean,
    hasReminder: Boolean,
    onBack: () -> Unit,
    onPin: () -> Unit,
    onRemind: () -> Unit,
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
            icon = TracepadIcons.Remind,
            name = if (hasReminder) "Change reminder" else "Remind me",
            shape = RoundedCornerShape(12.dp),
            onClick = onRemind,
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
internal fun BarButton(icon: ImageVector, name: String, shape: Shape, onClick: () -> Unit, width: Dp = 40.dp) {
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
internal fun EditorSheet(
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
internal fun SheetRow(icon: ImageVector, text: String, onClick: () -> Unit) {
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

/** Where the cursor goes next: an item, at the start of its text or at the end. */
private data class ItemFocus(val itemId: String, val atEnd: Boolean)

/**
 * Keep's checklist. Unticked items, then "List item", then the ticked ones under a divider and a
 * "N ticked items" line that folds them away. Enter splits an item at the cursor; Backspace on an empty
 * item removes it. Only the focused row shows its arrows and X. Folding is screen state only.
 */
@Composable
private fun Checklist(controller: EditorController, focusItemId: String?, focus: FocusRequester) {
    val ticked = controller.ticked
    val (done, open) = controller.shownItems.partition { it.id in ticked }
    var focusedId by remember { mutableStateOf<String?>(null) }
    var moveFocus by remember { mutableStateOf<ItemFocus?>(null) }
    var tickedShown by remember { mutableStateOf(true) }
    val row: @Composable (ChecklistItem) -> Unit = { item ->
        key(item.id) {
            ChecklistRow(
                item = item,
                done = item.id in ticked,
                focused = focusedId == item.id,
                focusRequest = moveFocus?.takeIf { it.itemId == item.id },
                onFocusRequestDone = { moveFocus = null },
                onFocusChanged = { has ->
                    if (has) focusedId = item.id else if (focusedId == item.id) focusedId = null
                },
                onTick = { controller.setTicked(item.id, it) },
                onText = { controller.updateItem(item.id, it) },
                onEnter = { cursor -> controller.splitItem(item.id, cursor)?.let { moveFocus = ItemFocus(it, atEnd = false) } },
                onBackspace = {
                    controller.removeEmptyItem(item.id)?.also { moveFocus = ItemFocus(it, atEnd = true) } != null
                },
                onUp = { controller.moveItem(item.id, -1) },
                onDown = { controller.moveItem(item.id, 1) },
                onRemove = { controller.removeItem(item.id) },
                startFocus = focus.takeIf { item.id == focusItemId },
            )
        }
    }
    open.forEach { row(it) }
    AddItemRow(onClick = { controller.addItem()?.let { moveFocus = ItemFocus(it, atEnd = false) } })
    if (done.isNotEmpty()) {
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        TickedHeader(count = done.size, shown = tickedShown, onClick = { tickedShown = !tickedShown })
        if (tickedShown) done.forEach { row(it) }
    }
}

/** A 24dp plus lined up with the checkboxes, then "List item". Adds an item at the end of the unticked ones. */
@Composable
private fun AddItemRow(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TracepadIcons.Add, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text("List item", style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
    }
}

/** "1 ticked item" or "N ticked items", with a chevron that points down while they show. */
@Composable
private fun TickedHeader(count: Int, shown: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            TracepadIcons.ExpandMore,
            contentDescription = null,
            modifier = Modifier.size(24.dp).rotate(if (shown) 0f else -90f),
            tint = colors.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (count == 1) "1 ticked item" else "$count ticked items",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * One item: at least 48dp, a 24dp checkbox 16dp from the start, 8dp, then the wrapping text. The arrows and
 * X show only while the text has focus. The checkbox and the buttons sit on the first line of the text.
 */
@Composable
private fun ChecklistRow(
    item: ChecklistItem,
    done: Boolean,
    focused: Boolean,
    focusRequest: ItemFocus?,
    onFocusRequestDone: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onTick: (Boolean) -> Unit,
    onText: (String) -> Unit,
    onEnter: (cursor: Int) -> Unit,
    onBackspace: () -> Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
    startFocus: FocusRequester?,
) {
    val colors = MaterialTheme.colorScheme
    val name = item.text.ifEmpty { "item" }
    val ownFocus = remember { FocusRequester() }
    val requester = startFocus ?: ownFocus
    // The field keeps the cursor; the controller's text wins when it changes from outside (a split).
    var field by remember { mutableStateOf(TextFieldValue(item.text)) }
    val value = if (field.text == item.text) field else field.copy(text = item.text)
    LaunchedEffect(focusRequest) {
        if (focusRequest != null) {
            field = TextFieldValue(item.text, TextRange(if (focusRequest.atEnd) item.text.length else 0))
            requester.requestFocus()
            onFocusRequestDone()
        }
    }
    val style = MaterialTheme.typography.bodyLarge.let {
        if (done) it.copy(color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough) else it.copy(color = colors.onSurface)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp, end = 4.dp)) {
        ChecklistBox(done, name, onTick, Modifier.padding(top = 4.dp).testTag(checklistTickTag(item.id)))
        BasicTextField(
            value = value,
            onValueChange = { next ->
                val newline = next.text.indexOf('\n')
                if (newline < 0) {
                    field = next
                    onText(next.text)
                } else {
                    val text = next.text.replace("\n", "")
                    field = TextFieldValue(text.substring(0, newline), TextRange(newline))
                    onText(text)
                    onEnter(newline)
                }
            },
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp)
                .testTag(checklistItemTag(item.id))
                .focusRequester(requester)
                .onFocusChanged { onFocusChanged(it.isFocused) }
                .onPreviewKeyEvent { event ->
                    event.type == KeyEventType.KeyDown && event.key == Key.Backspace &&
                        value.text.isEmpty() && value.selection.start == 0 && onBackspace()
                },
            textStyle = style,
            cursorBrush = SolidColor(colors.primary),
        )
        if (focused) {
            RowButton(TracepadIcons.ArrowUp, "Move $name up", onUp)
            RowButton(TracepadIcons.ArrowDown, "Move $name down", onDown)
            RowButton(TracepadIcons.Close, "Remove $name", onRemove)
        }
    }
}

/** A 40dp touch area around a 24dp box: outlined in #5F6368, or filled with a white check once ticked. */
@Composable
private fun ChecklistBox(done: Boolean, name: String, onTick: (Boolean) -> Unit, modifier: Modifier) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .toggleable(value = done, role = Role.Checkbox, onValueChange = onTick)
            .focusProperties { canFocus = false }
            .semantics { contentDescription = "Tick $name" },
        contentAlignment = Alignment.Center,
    ) {
        // Material's 24dp checkbox: an 18dp square with 2dp corners.
        Box(
            Modifier
                .size(18.dp)
                .let {
                    if (done) it.background(grey, RoundedCornerShape(2.dp)) else it.border(2.dp, grey, RoundedCornerShape(2.dp))
                },
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(TracepadIcons.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
        }
    }
}

/** An item's arrow or X: a 24dp icon in #5F6368 in a 40dp target. It never takes the focus from the text. */
@Composable
private fun RowButton(icon: ImageVector, name: String, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(top = 4.dp)
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .focusProperties { canFocus = false },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = name, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
