package com.tracepad.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.LabelEntity
import com.tracepad.ui.TracepadIcons

const val LABEL_NOTE_SCREEN_TAG = "label-note-screen"
const val LABEL_NAME_FIELD_TAG = "label-name-field"

fun labelOptionTag(labelId: String) = "label-option-$labelId"

/**
 * Keep's "Label note", drawn over the editor so the note and its draft stay open. Tick the labels this
 * note carries, or type a new name and create it. Adding and removing each add a history entry.
 * The back arrow and system Back return to the note.
 */
@Composable
internal fun LabelNoteScreen(
    labels: List<LabelEntity>,
    checked: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onCreate: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var name by rememberSaveable { mutableStateOf("") }
    val typed = name.trim()
    val shown = labels.filter { typed.isEmpty() || it.name.contains(typed, ignoreCase = true) }
    val canCreate = typed.isNotEmpty() && labels.none { it.name.equals(typed, ignoreCase = true) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
            .testTag(LABEL_NOTE_SCREEN_TAG),
    ) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(TracepadIcons.Back, contentDescription = "Back", modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            val style = MaterialTheme.typography.bodyLarge
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.weight(1f).testTag(LABEL_NAME_FIELD_TAG),
                singleLine = true,
                textStyle = style.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { field ->
                    Box {
                        if (name.isEmpty()) Text("Enter label name", style = style, color = colors.onSurfaceVariant)
                        field()
                    }
                },
            )
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (canCreate) {
                LabelRow(
                    icon = TracepadIcons.Add,
                    text = "Create \"$typed\"",
                    modifier = Modifier.clickable(role = Role.Button) {
                        onCreate(typed)
                        name = ""
                    },
                )
            }
            shown.forEach { label ->
                val on = label.id in checked
                LabelRow(
                    icon = TracepadIcons.Label,
                    text = label.name,
                    modifier = Modifier
                        .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle(label.id, it) })
                        .testTag(labelOptionTag(label.id)),
                ) {
                    // The whole row ticks; the box only shows the state.
                    Checkbox(checked = on, onCheckedChange = null)
                }
            }
        }
    }
}

/** A 56dp row: a 24dp grey icon 16dp from the start, 16dp, the words on one line, then [end]. */
@Composable
private fun LabelRow(icon: ImageVector, text: String, modifier: Modifier, end: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        end()
    }
}
