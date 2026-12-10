package com.tracepad.ui.history

import com.tracepad.data.local.HistoryEventEntity
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.displayedBody
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// The history timeline. The same rules as web/src/features/history/timeline.ts.
// Newest first. A version's time is created_at; an entry's time is occurred_at.
// Color is not a history event, so a color change never appears here.

sealed interface TimelineEntry {
    val id: String
    val at: Instant
    val deviceId: String?

    data class Version(val version: NoteVersionEntity) : TimelineEntry {
        override val id get() = version.id
        override val at get() = version.createdAt
        override val deviceId get() = version.deviceId
    }

    data class Event(val event: HistoryEventEntity) : TimelineEntry {
        override val id get() = event.id
        override val at get() = event.occurredAt
        override val deviceId get() = event.deviceId
    }
}

/** Versions and entries in one list, newest first. The same time is ordered by id, descending. */
fun mergeTimeline(versions: List<NoteVersionEntity>, events: List<HistoryEventEntity>): List<TimelineEntry> =
    (versions.map { TimelineEntry.Version(it) } + events.map { TimelineEntry.Event(it) })
        .sortedWith(compareByDescending<TimelineEntry> { it.at }.thenByDescending { it.id })

fun historyEventLabel(type: HistoryEventType): String = when (type) {
    HistoryEventType.PINNED -> "Pinned"
    HistoryEventType.UNPINNED -> "Unpinned"
    HistoryEventType.LABEL_ADDED -> "Label added"
    HistoryEventType.LABEL_REMOVED -> "Label removed"
    HistoryEventType.ARCHIVED -> "Archived"
    HistoryEventType.UNARCHIVED -> "Unarchived"
    HistoryEventType.AUTO_ARCHIVED -> "Auto-archived"
    HistoryEventType.TRASHED -> "Trashed"
    HistoryEventType.RESTORED -> "Restored"
    HistoryEventType.TICKED -> "Ticked"
    HistoryEventType.UNTICKED -> "Unticked"
    HistoryEventType.REMINDER_SET -> "Reminder set"
    HistoryEventType.REMINDER_CHANGED -> "Reminder changed"
    HistoryEventType.REMINDER_REMOVED -> "Reminder removed"
    HistoryEventType.CONFLICT_RESOLVED -> "Conflict resolved"
}

/** The device that wrote the entry. A server job has no device. */
fun deviceLabel(deviceId: String?, localDeviceId: String): String = when (deviceId) {
    null -> "Server"
    localDeviceId -> "This device"
    else -> deviceId
}

private val HISTORY_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK).withZone(ZoneOffset.UTC)

/** A stable clock time, in UTC, as on the web: "1 Mar 2025, 08:00 UTC". */
fun formatHistoryTime(at: Instant): String = "${HISTORY_TIME.format(at)} UTC"

/** The title and the words a version shows. Checklist items are lines. */
data class VersionText(val title: String, val body: String)

fun versionText(version: NoteVersionEntity): VersionText =
    VersionText(
        title = version.title.orEmpty(),
        body = displayedBody(version.kind, version.body, version.checklistItems).orEmpty(),
    )

/** One line for the timeline: "Title: body", whitespace folded, cut at 80 characters. */
fun versionPreview(version: NoteVersionEntity): String {
    val text = versionText(version)
    val parts = listOf(text.title.trim(), text.body.trim()).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "Empty note"
    val line = parts.joinToString(": ").replace(Regex("\\s+"), " ")
    return if (line.length <= 80) line else line.take(79) + "…"
}
