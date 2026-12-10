package com.tracepad.ui.board

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import com.tracepad.data.local.BoardCard
import com.tracepad.domain.displayedBody

fun noteCardTag(noteId: String) = "note-card-$noteId"

/** The card's color. Null and anything that isn't a color is the default white. */
internal fun cardColor(color: String?): Color? =
    color?.let { runCatching { Color(it.toColorInt()) }.getOrNull() }

fun daysLeftLabel(days: Int): String = if (days == 1) "1 day left" else "$days days left"

fun archivedMarkTag(noteId: String) = "archived-mark-$noteId"

/**
 * A Keep card: title, a preview of the words, label chips, and the color. Trash cards show days left.
 * [markArchived] adds the "Archived" word, for archived notes brought in by search.
 */
@Composable
fun NoteCard(
    card: BoardCard,
    grid: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    markArchived: Boolean = false,
) {
    val title = card.version.title
    val body = displayedBody(card.version.kind, card.version.body, card.version.checklistItems)
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().testTag(noteCardTag(card.note.id)),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(
            containerColor = cardColor(card.note.color) ?: MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (markArchived && card.note.isArchived) {
                Text("Archived", modifier = Modifier.testTag(archivedMarkTag(card.note.id)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (title == null && body == null) {
                Text("Untitled", style = MaterialTheme.typography.titleMedium)
            }
            title?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            body?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = if (grid) 10 else 4,
                    overflow = TextOverflow.Ellipsis)
            }
            if (card.labels.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    card.labels.forEach { label ->
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(label.name, Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            card.daysLeft?.let {
                Text(daysLeftLabel(it), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
