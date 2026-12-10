package com.tracepad.domain

import java.time.Instant

// Allowed values from docs/Tracepad-Schema.md. `value` is the text stored and sent,
// so it matches the CHECK constraints on the server and the web app's types.

enum class NoteKind(val value: String) {
    TEXT("text"),
    CHECKLIST("checklist"),
}

enum class HistoryEventType(val value: String) {
    PINNED("pinned"),
    UNPINNED("unpinned"),
    LABEL_ADDED("label_added"),
    LABEL_REMOVED("label_removed"),
    ARCHIVED("archived"),
    UNARCHIVED("unarchived"),
    AUTO_ARCHIVED("auto_archived"),
    TRASHED("trashed"),
    RESTORED("restored"),
    TICKED("ticked"),
    UNTICKED("unticked"),
    REMINDER_SET("reminder_set"),
    REMINDER_CHANGED("reminder_changed"),
    REMINDER_REMOVED("reminder_removed"),
    CONFLICT_RESOLVED("conflict_resolved"),
}

enum class EntityType(val value: String) {
    NOTE("note"),
    VERSION("version"),
    DRAFT("draft"),
    TICK("tick"),
    CONFLICT("conflict"),
    HISTORY("history"),
    LABEL("label"),
    NOTE_LABEL("note_label"),
    REMINDER("reminder"),
}

enum class ChangeOp(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    PURGE("purge"),
}

enum class OutboxStatus(val value: String) {
    PENDING("pending"),
    SENT("sent"),
}

/** One line of a checklist, stored inside a version's or a draft's `checklist_items`. */
data class ChecklistItem(
    val id: String,
    val text: String,
    val position: Double,
)

/** Two edits built on the same parent. Both versions are kept; a pick only moves the note's pointer. */
data class Conflict(
    val id: String,
    val noteId: String,
    val mergedVersionId: String,
    val conflictingVersionId: String,
    val detectedAt: Instant,
    val resolvedAt: Instant?,
    val chosenVersionId: String?,
)
