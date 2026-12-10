package com.tracepad.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.NOTE_COLORS
import com.tracepad.ui.board.cardColor

const val LABEL_NAME_FIELD_TAG = "label-name-field"

fun labelOptionTag(labelId: String) = "label-option-$labelId"

/** The color swatches. Color changes the card only: no history entry, no version. */
@Composable
fun ColorDialog(selected: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Color") },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NOTE_COLORS.forEach { color ->
                    val isSelected = color.value == selected
                    Surface(
                        shape = CircleShape,
                        color = cardColor(color.value) ?: MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            if (isSelected) 2.dp else 1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier
                            .size(40.dp)
                            .semantics {
                                contentDescription = color.name
                                this.selected = isSelected
                            }
                            .clickable { onPick(color.value) },
                    ) {}
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/**
 * Keep's "Label note": tick the labels this note carries, or type a new name and create it.
 * Adding and removing each add a history entry.
 */
@Composable
fun LabelNoteDialog(
    labels: List<LabelEntity>,
    checked: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val typed = name.trim()
    val shown = labels.filter { typed.isEmpty() || it.name.contains(typed, ignoreCase = true) }
    val canCreate = typed.isNotEmpty() && labels.none { it.name.equals(typed, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Label note") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("Enter label name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag(LABEL_NAME_FIELD_TAG),
                )
                Spacer(Modifier.padding(4.dp))
                shown.forEach { label ->
                    val on = label.id in checked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag(labelOptionTag(label.id))
                            .clickable { onToggle(label.id, !on) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = { onToggle(label.id, it) })
                        Text(label.name)
                    }
                }
                if (canCreate) {
                    TextButton(onClick = {
                        onCreate(typed)
                        name = ""
                    }) { Text("Create \"$typed\"") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
