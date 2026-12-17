package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import androidx.core.graphics.toColorInt

/** A card color. A null value is the default white. */
data class NoteColor(val name: String, val value: String?)

/** Card colors, the same as web/src/features/labels/colors.ts. Color is not a history event. */
val NOTE_COLORS: List<NoteColor> = listOf(
    NoteColor("Default", null),
    NoteColor("Red", "#f28b82"),
    NoteColor("Yellow", "#fff475"),
    NoteColor("Green", "#ccff90"),
    NoteColor("Blue", "#aecbfa"),
    NoteColor("Gray", "#e8eaed"),
)

/** The dark theme's shade of each stored color. The stored value never changes. */
private val DARK_NOTE_SURFACES: Map<String, Color> = mapOf(
    "#f28b82" to Color(0xFF5C2B29),
    "#fff475" to Color(0xFF635D19),
    "#ccff90" to Color(0xFF345920),
    "#aecbfa" to Color(0xFF1E3A5F),
    "#e8eaed" to Color(0xFF3C3F43),
)

/** Whether a stored color draws as the default page: null, or anything that isn't a color. */
fun isDefaultNoteColor(value: String?): Boolean = parseNoteColor(value) == null

private fun parseNoteColor(value: String?): Color? =
    value?.let { runCatching { Color(it.toColorInt()) }.getOrNull() }

/**
 * How a note's stored [value] is drawn. Light draws the stored color; dark draws its darker shade.
 * Default (null, or anything that isn't a color) is the theme's surface.
 */
fun noteSurface(value: String?, dark: Boolean): Color {
    val surface = if (dark) TracepadDarkColors.surface else TracepadLightColors.surface
    val parsed = parseNoteColor(value) ?: return surface
    if (!dark) return parsed
    return DARK_NOTE_SURFACES[value!!.lowercase()] ?: parsed
}
