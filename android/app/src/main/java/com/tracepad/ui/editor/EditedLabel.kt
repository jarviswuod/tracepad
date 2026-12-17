package com.tracepad.ui.editor

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The More sheet's first line, from the note's updated time: the time alone if it's today, in the
 * phone's 12- or 24-hour setting ("Edited 10:24 AM"), "Edited Nov 3" earlier this year, and
 * "Edited Apr 29, 2024" before that.
 */
fun editedLabel(
    updatedAt: Instant,
    now: Instant,
    zone: ZoneId,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault(),
): String {
    val at = updatedAt.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val pattern = when {
        at.toLocalDate() == today -> if (is24Hour) "HH:mm" else "h:mm a"
        at.year == today.year -> "MMM d"
        else -> "MMM d, yyyy"
    }
    return "Edited " + DateTimeFormatter.ofPattern(pattern, locale).format(at)
}
