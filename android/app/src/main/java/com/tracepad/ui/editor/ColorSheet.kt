package com.tracepad.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tracepad.ui.NOTE_COLORS
import com.tracepad.ui.NoteColor
import com.tracepad.ui.TracepadIcons
import com.tracepad.ui.TracepadTheme
import com.tracepad.ui.noteSurface

const val COLOR_SWATCHES_TAG = "color-swatches"

fun colorSwatchTag(name: String) = "color-swatch-${name.lowercase()}"

/**
 * The Color sheet's content: the heading, then one round swatch per note color in a row that scrolls
 * sideways. A tap picks the color at once; the sheet stays open. Color adds no history entry.
 */
@Composable
internal fun ColorSwatches(selected: String?, onPick: (String?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        "Color",
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        style = MaterialTheme.typography.titleSmall,
        color = colors.onSurfaceVariant,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .testTag(COLOR_SWATCHES_TAG),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NOTE_COLORS.forEach { color -> Swatch(color, color.value == selected, onClick = { onPick(color.value) }) }
    }
}

@Composable
private fun Swatch(color: NoteColor, isSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(noteSurface(color.value, TracepadTheme.isDark))
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) colors.primary else colors.outlineVariant,
                shape = CircleShape,
            )
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = color.name }
            .testTag(colorSwatchTag(color.name)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isSelected -> Icon(TracepadIcons.Check, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onSurface)
            color.value == null -> Icon(
                TracepadIcons.ColorReset,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}
