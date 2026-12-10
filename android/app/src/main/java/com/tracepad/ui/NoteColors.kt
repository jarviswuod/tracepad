package com.tracepad.ui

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
