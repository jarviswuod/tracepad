package com.tracepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.domain.NoteKind
import com.tracepad.domain.checklistDisplayOrder

const val READ_ONLY_NOTE_TAG = "read-only-note"
const val READ_ONLY_TITLE_TAG = "read-only-title"
const val READ_ONLY_BODY_TAG = "read-only-body"
const val READ_ONLY_LABELS_TAG = "read-only-labels"

/** One checklist item's line, and its checkbox icon. */
fun readOnlyItemTag(itemId: String) = "read-only-item-$itemId"

fun readOnlyItemBoxTag(itemId: String) = "read-only-item-box-$itemId"

private val TEXT = Color(0xFF202124)
private val SECONDARY = Color(0xFF5F6368)
private val CHIP_FILL = Color.Black.copy(alpha = 0.08f)

/**
 * A version's title and words, shown as text with no field to type in, in the editor's sizes and spacing.
 * A checklist shows each item on its own line with a checkbox icon; [ticked] items are struck through at the
 * bottom. Used for old versions and the trash. [labels] show as the editor's chips, not tappable.
 * [onTap] runs when the text is tapped.
 */
@Composable
fun ReadOnlyNote(
    version: NoteVersionEntity,
    modifier: Modifier = Modifier,
    ticked: Set<String> = emptySet(),
    labels: List<String> = emptyList(),
    onTap: (() -> Unit)? = null,
) {
    val type = MaterialTheme.typography
    Column(
        modifier = modifier
            .testTag(READ_ONLY_NOTE_TAG)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .let { if (onTap != null) it.pointerInput(onTap) { detectTapGestures { onTap() } } else it },
    ) {
        Spacer(Modifier.height(8.dp))
        version.title?.let {
            Text(
                it,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(READ_ONLY_TITLE_TAG),
                style = type.titleLarge,
                color = TEXT,
            )
            Spacer(Modifier.height(4.dp))
        }
        if (version.kind == NoteKind.CHECKLIST) {
            checklistDisplayOrder(version.checklistItems.orEmpty(), ticked).forEach { item ->
                val done = item.id in ticked
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(readOnlyItemTag(item.id)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (done) TracepadIcons.CheckBox else TracepadIcons.CheckBoxOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp).testTag(readOnlyItemBoxTag(item.id)),
                        tint = SECONDARY,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.text,
                        style = if (done) type.bodyLarge.copy(textDecoration = TextDecoration.LineThrough) else type.bodyLarge,
                        color = if (done) SECONDARY else TEXT,
                    )
                }
            }
        } else {
            version.body?.let {
                Text(
                    it,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(READ_ONLY_BODY_TAG),
                    style = type.bodyLarge,
                    color = TEXT,
                )
            }
        }
        if (labels.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp).testTag(READ_ONLY_LABELS_TAG),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                labels.forEach { name ->
                    Box(Modifier.background(CHIP_FILL, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(name, style = type.bodyMedium, color = TEXT)
                    }
                }
            }
        }
        // So the end of a long note clears the bottom bar.
        Spacer(Modifier.height(24.dp))
    }
}
