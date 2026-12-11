package com.tracepad.ui.board

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.TracepadIcons

const val NEW_LABEL_FIELD_TAG = "new-label-field"

fun renameLabelFieldTag(labelId: String) = "rename-label-$labelId"

/**
 * Keep's "Edit labels": create on top, rename in place, delete after a confirmation.
 * Each callback returns false when the name was refused (blank or already used).
 * [focusNewLabel] focuses the "Create new label" field and raises the keyboard when it opens.
 */
@Composable
fun EditLabelsDialog(
    labels: List<LabelEntity>,
    focusNewLabel: Boolean = false,
    onCreate: suspend (String) -> Boolean,
    onRename: suspend (String, String) -> Boolean,
    onDelete: (String) -> Unit,
    runAction: (suspend () -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<LabelEntity?>(null) }
    val newLabelFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit labels") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = {
                            newName = it
                            error = null
                        },
                        placeholder = { Text("Create new label") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(newLabelFocus).testTag(NEW_LABEL_FIELD_TAG),
                    )
                    if (focusNewLabel) {
                        LaunchedEffect(Unit) {
                            newLabelFocus.requestFocus()
                            keyboard?.show()
                        }
                    }
                    TextButton(onClick = {
                        val name = newName
                        runAction {
                            if (onCreate(name)) newName = "" else error = "That label already exists or is blank."
                        }
                    }) { Text("Save") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                labels.forEach { label ->
                    key(label.id) {
                        LabelRow(
                            label = label,
                            onRename = { name -> runAction { if (!onRename(label.id, name)) error = "That label already exists or is blank." } },
                            onDelete = { deleting = label },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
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

@Composable
private fun LabelRow(label: LabelEntity, onRename: (String) -> Unit, onDelete: () -> Unit) {
    var name by remember(label.name) { mutableStateOf(label.name) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onDelete) { Icon(TracepadIcons.Delete, contentDescription = "Delete ${label.name}") }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag(renameLabelFieldTag(label.id)),
        )
        IconButton(onClick = { onRename(name) }) { Icon(TracepadIcons.Edit, contentDescription = "Rename ${label.name}") }
    }
}
