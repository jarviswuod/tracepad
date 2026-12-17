package com.tracepad.ui.board

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.BoardCard
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.NoteKind
import com.tracepad.domain.checklistDisplayOrder
import com.tracepad.domain.displayedBody
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.TracepadTheme
import com.tracepad.ui.isDefaultNoteColor
import com.tracepad.ui.noteSurface

fun noteCardTag(noteId: String) = "note-card-$noteId"

fun daysLeftLabel(days: Int): String = if (days == 1) "1 day left" else "$days days left"

fun conflictBadgeTag(noteId: String) = "conflict-badge-$noteId"

fun trashEditedTag(noteId: String) = "trash-edited-$noteId"

/**
 * "Edited on Phone after being trashed." The device's name when this device knows it, "this device" for its
 * own edit, and "another device" otherwise.
 */
fun editedAfterTrashText(editedBy: String, deviceName: String?, localDeviceId: String): String {
    val where = when {
        editedBy == localDeviceId -> "this device"
        deviceName != null -> deviceName
        else -> "another device"
    }
    return "Edited on $where after being trashed."
}

fun archivedMarkTag(noteId: String) = "archived-mark-$noteId"

/** One unticked item row on a checklist card. */
fun cardItemTag(noteId: String, itemId: String) = "card-item-$noteId-$itemId"

/** The label chips row on a card. */
fun cardChipsTag(noteId: String) = "card-chips-$noteId"

/** The line under a checklist card's items that counts the ticked ones. */
fun tickedItemsLabel(count: Int): String = if (count == 1) "+ 1 ticked item" else "+ $count ticked items"

const val CARD_MAX_ITEMS = 8
const val CARD_MAX_CHIPS = 2
const val CARD_GRID_BODY_LINES = 10
const val CARD_LIST_BODY_LINES = 6

/** What a checklist card shows: up to [max] unticked items in position order, and how many are ticked. */
data class ChecklistPreview(val unticked: List<ChecklistItem>, val tickedCount: Int)

fun checklistPreview(items: List<ChecklistItem>, ticked: Set<String>, max: Int = CARD_MAX_ITEMS): ChecklistPreview {
    val (done, open) = checklistDisplayOrder(items, ticked).partition { it.id in ticked }
    return ChecklistPreview(open.take(max), done.size)
}

/** The chip words a card shows: the first [max] label names, then "+N" for the rest. */
fun cardChips(names: List<String>, max: Int = CARD_MAX_CHIPS): List<String> =
    if (names.size <= max) names else names.take(max) + "+${names.size - max}"

/**
 * A Keep card: title, a preview of the words or the unticked items, label chips, and the color.
 * Trash cards show days left. [markArchived] adds the "Archived" word, for archived notes brought in by search.
 */
@Composable
fun NoteCard(
    card: BoardCard,
    grid: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    markArchived: Boolean = false,
    /** Opens the compare screen. The badge shows when the card has an open conflict and this is set. */
    onConflict: (() -> Unit)? = null,
    /** The trash card's "Edited on Phone after being trashed." line, with its Restore? button. */
    trashEdited: String? = null,
    onRestore: (() -> Unit)? = null,
) {
    val noteId = card.note.id
    val title = card.version.title
    val body = displayedBody(card.version.kind, card.version.body, card.version.checklistItems)
    val fill = noteSurface(card.note.color, TracepadTheme.isDark)
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val text = colors.onSurface
    val secondary = colors.onSurfaceVariant
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().testTag(noteCardTag(noteId)),
        shape = RoundedCornerShape(12.dp),
        // A white (default) card gets a thin edge; a colored card is edged by its own fill.
        border = if (isDefaultNoteColor(card.note.color)) BorderStroke(1.dp, TracepadTheme.extra.cardBorder) else null,
        colors = CardDefaults.cardColors(containerColor = fill, contentColor = text),
        elevation = CardDefaults.cardElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (card.conflictId != null && onConflict != null) {
                Surface(
                    onClick = onConflict,
                    modifier = Modifier.testTag(conflictBadgeTag(noteId))
                        .semantics { contentDescription = "Conflict: compare versions" },
                    shape = RoundedCornerShape(8.dp),
                    color = colors.errorContainer,
                ) {
                    Text(
                        "Conflict",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = type.labelMedium,
                        color = colors.onErrorContainer,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            if (markArchived && card.note.isArchived) {
                Text("Archived", modifier = Modifier.testTag(archivedMarkTag(noteId)),
                    style = type.labelSmall, color = TracepadTheme.extra.accentText)
                Spacer(Modifier.height(4.dp))
            }
            if (title == null && body == null) {
                Text("Untitled", style = type.titleMedium, color = text)
            }
            title?.let {
                Text(it, style = type.titleMedium, color = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (body != null) {
                if (title != null) Spacer(Modifier.height(4.dp))
                if (card.version.kind == NoteKind.CHECKLIST) {
                    ChecklistLines(noteId, checklistPreview(card.version.checklistItems.orEmpty(), card.tickedItemIds))
                } else {
                    Text(body, style = type.bodyMedium, color = text,
                        maxLines = if (grid) CARD_GRID_BODY_LINES else CARD_LIST_BODY_LINES,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            if (card.labels.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    modifier = Modifier.testTag(cardChipsTag(noteId)),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    cardChips(card.labels.map { it.name }).forEach { LabelChip(it) }
                }
            }
            if (trashEdited != null) {
                Spacer(Modifier.height(12.dp))
                Column(Modifier.testTag(trashEditedTag(noteId))) {
                    Text(trashEdited, style = type.bodySmall, color = text)
                    if (onRestore != null) {
                        TextButton(onClick = onRestore, contentPadding = PaddingValues(0.dp)) { Text("Restore?") }
                    }
                }
            }
            card.daysLeft?.let {
                Spacer(Modifier.height(12.dp))
                Text(daysLeftLabel(it), style = type.labelSmall, color = secondary)
            }
        }
    }
}

@Composable
private fun ChecklistLines(noteId: String, preview: ChecklistPreview) {
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val text = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    preview.unticked.forEach { item ->
        Row(Modifier.testTag(cardItemTag(noteId, item.id)), verticalAlignment = Alignment.CenterVertically) {
            Icon(TracepadIcons.CheckBoxOutline, contentDescription = null, modifier = Modifier.size(18.dp),
                tint = secondary)
            Spacer(Modifier.width(8.dp))
            Text(item.text, style = bodyStyle, color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (preview.tickedCount > 0) {
        Text(tickedItemsLabel(preview.tickedCount), style = bodyStyle, color = secondary)
    }
}

@Composable
private fun LabelChip(text: String) {
    Box(
        Modifier
            .widthIn(max = 120.dp)
            .background(TracepadTheme.extra.chipFill, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}
