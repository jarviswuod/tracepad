package com.tracepad.ui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.TracepadIcons

const val EDIT_LABELS_SCREEN_TAG = "edit-labels-screen"
const val NEW_LABEL_FIELD_TAG = "new-label-field"

fun renameLabelFieldTag(labelId: String) = "rename-label-$labelId"

private const val REFUSED = "That label already exists or is blank."

/** Which row's name was refused: the "Create new label" row, or a label's id. Typing in any row clears it. */
private const val NEW_ROW = ""

/**
 * Keep's "Edit labels" page: create on top, rename in place, delete after a question.
 * [onCreate] and [onRename] return false when the name was refused (blank or already used).
 * [focusNew] focuses the "Create new label" field and raises the keyboard when the page opens.
 */
@Composable
fun EditLabelsScreen(
    labels: List<LabelEntity>,
    focusNew: Boolean,
    onCreate: suspend (String) -> Boolean,
    onRename: suspend (String, String) -> Boolean,
    onDelete: (String) -> Unit,
    runAction: (suspend () -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    var refusedRow by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<LabelEntity?>(null) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
            .testTag(EDIT_LABELS_SCREEN_TAG),
    ) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(TracepadIcons.Back, contentDescription = "Back", modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Text("Edit labels", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            NewLabelRow(
                focusNew = focusNew,
                refused = refusedRow == NEW_ROW,
                onEdit = { refusedRow = null },
                onCreate = { name, created ->
                    runAction {
                        if (onCreate(name)) {
                            if (refusedRow == NEW_ROW) refusedRow = null
                            created()
                        } else {
                            refusedRow = NEW_ROW
                        }
                    }
                },
            )
            HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant)
            labels.forEach { label ->
                key(label.id) {
                    LabelRow(
                        label = label,
                        refused = refusedRow == label.id,
                        onEdit = { refusedRow = null },
                        onRename = { name, renamed ->
                            runAction {
                                if (onRename(label.id, name)) {
                                    if (refusedRow == label.id) refusedRow = null
                                    renamed()
                                } else {
                                    refusedRow = label.id
                                }
                            }
                        },
                        onDelete = { deleting = label },
                    )
                }
            }
        }
    }
    deleting?.let { label ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete label?") },
            text = { Text("\"${label.name}\" will be removed from every note. The notes stay.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(label.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** "Create new label": a plus, or an X that clears and drops focus while the field has focus; a check at the end. */
@Composable
private fun NewLabelRow(
    focusNew: Boolean,
    refused: Boolean,
    onEdit: () -> Unit,
    onCreate: (name: String, created: () -> Unit) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Only on the first open, not again after rotation.
    var pendingFocus by rememberSaveable { mutableStateOf(focusNew) }
    if (pendingFocus) {
        LaunchedEffect(Unit) {
            focus.requestFocus()
            keyboard?.show()
            pendingFocus = false
        }
    }
    val create = { onCreate(name) { name = "" } }
    EditRow(
        start = {
            if (focused) {
                RowButton(TracepadIcons.Close, "Cancel") {
                    name = ""
                    onEdit()
                    focusManager.clearFocus()
                }
            } else {
                RowIcon(TracepadIcons.Add)
            }
        },
        field = {
            LabelField(
                value = name,
                onValueChange = {
                    name = it
                    onEdit()
                },
                placeholder = "Create new label",
                tag = NEW_LABEL_FIELD_TAG,
                onDone = create,
                modifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
            )
        },
        end = { RowButton(TracepadIcons.Check, "Create label", onClick = create) },
        refused = refused,
    )
}

/** A label: its icon, its name as a field, and a pencil. While the field has focus: a trash can and a check. */
@Composable
private fun LabelRow(
    label: LabelEntity,
    refused: Boolean,
    onEdit: () -> Unit,
    onRename: (name: String, renamed: () -> Unit) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(label.name) { mutableStateOf(label.name) }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Bumped after a rename is saved, so focus drops from the composition rather than from the write.
    var renames by remember { mutableIntStateOf(0) }
    LaunchedEffect(renames) { if (renames > 0) focusManager.clearFocus() }
    val rename = { onRename(name) { renames++ } }
    EditRow(
        start = {
            if (focused) RowButton(TracepadIcons.Delete, "Delete ${label.name}", onClick = onDelete) else RowIcon(TracepadIcons.Label)
        },
        field = {
            LabelField(
                value = name,
                onValueChange = {
                    name = it
                    onEdit()
                },
                placeholder = "",
                tag = renameLabelFieldTag(label.id),
                onDone = rename,
                modifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
            )
        },
        end = {
            if (focused) {
                RowButton(TracepadIcons.Check, "Rename ${label.name}", onClick = rename)
            } else {
                // The pencil puts the cursor in the name.
                RowButton(TracepadIcons.Edit, "Edit ${label.name}") { focus.requestFocus() }
            }
        },
        refused = refused,
    )
}

/**
 * A 56dp row. The start and end slots are 48dp, 4dp from the edges, so their 24dp icons sit 16dp in.
 * A refused name shows the error under the row.
 */
@Composable
private fun EditRow(
    start: @Composable () -> Unit,
    field: @Composable () -> Unit,
    end: @Composable () -> Unit,
    refused: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { start() }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) { field() }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { end() }
    }
    if (refused) {
        Text(
            REFUSED,
            modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun RowButton(icon: ImageVector, name: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = name, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A name field in bodyLarge: no container, no underline. Done on the keyboard saves. */
@Composable
private fun LabelField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    tag: String,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().testTag(tag),
        singleLine = true,
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style, color = colors.onSurfaceVariant)
                inner()
            }
        },
    )
}
