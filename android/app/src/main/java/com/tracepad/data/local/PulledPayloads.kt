package com.tracepad.data.local

import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

// Pulled payloads, in the shape of the contract's *Payload schemas (contract/openapi.yaml), as device rows.
// The reverse of OutboxPayloads.kt. A payload that doesn't look like the contract gives null, and sync
// skips that row so one bad row cannot block the bookmark. Room keeps milliseconds, so times are cut to them.

/** One change_log row from /sync/pull, in device terms. */
data class PulledChange(
    val seq: Long,
    val entityType: EntityType,
    val entityId: String,
    val op: ChangeOp,
    val payload: JsonObject,
    /** Server receive time. "Later wins" for note rows uses it, never a device clock. */
    val receivedAt: Instant,
    /** The device that pushed the row, and its name ("Laptop"). */
    val deviceId: String?,
    val deviceName: String?,
) {
    val isRemoval: Boolean get() = op == ChangeOp.DELETE || op == ChangeOp.PURGE

    /** The note this row belongs to, or null for a label and for removals that don't name a note. */
    val noteId: String?
        get() = when {
            isRemoval -> if (entityType in REMOVALS_BY_NOTE) entityId else null
            entityType == EntityType.NOTE -> payload.text("id")
            entityType == EntityType.LABEL -> null
            else -> payload.text("note_id")
        }

    private companion object {
        /** A delete or purge of these names the note in entity_id. A draft delete is also keyed by device_id. */
        val REMOVALS_BY_NOTE = setOf(EntityType.NOTE, EntityType.REMINDER, EntityType.DRAFT)
    }
}

/** An ISO 8601 time with any offset, as an instant in milliseconds. */
internal fun parseTime(text: String): Instant? =
    runCatching { OffsetDateTime.parse(text).toInstant().truncatedTo(ChronoUnit.MILLIS) }.getOrNull()

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.flag(key: String): Boolean? = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private fun JsonObject.time(key: String): Instant? = text(key)?.let(::parseTime)

/** A field that may be null: Result.success(null) for JSON null or a missing key, failure for a wrong type. */
private fun JsonObject.optionalTime(key: String): Result<Instant?> = when (val value = get(key)) {
    null, JsonNull -> Result.success(null)
    else -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::parseTime)
        ?.let { Result.success(it) } ?: Result.failure(IllegalArgumentException(key))
}

private fun JsonObject.kind(): NoteKind? = text("kind")?.let { k -> NoteKind.entries.firstOrNull { it.value == k } }

private fun JsonObject.items(): Result<List<ChecklistItem>?> = when (val value = get("checklist_items")) {
    null, JsonNull -> Result.success(null)
    is JsonArray -> runCatching {
        value.map { element ->
            val item = element as JsonObject
            ChecklistItem(
                id = item.text("id")!!,
                text = item.text("text")!!,
                position = (item.getValue("position") as JsonPrimitive).doubleOrNull!!,
            )
        }
    }
    else -> Result.failure(IllegalArgumentException("checklist_items"))
}

internal fun pulledNote(payload: JsonObject): NoteEntity? {
    val id = payload.text("id") ?: return null
    val updatedAt = payload.time("updated_at") ?: return null
    return NoteEntity(
        id = id,
        userId = null,
        currentVersionId = payload.text("current_version_id"),
        isPinned = payload.flag("is_pinned") ?: false,
        isArchived = payload.flag("is_archived") ?: false,
        color = payload.text("color"),
        trashedAt = payload.optionalTime("trashed_at").getOrElse { return null },
        sortPosition = null,
        createdAt = payload.time("created_at") ?: updatedAt,
        updatedAt = updatedAt,
        serverUpdatedAt = null,
    )
}

internal fun pulledVersion(payload: JsonObject, receivedAt: Instant): NoteVersionEntity? {
    val id = payload.text("id") ?: return null
    val noteId = payload.text("note_id") ?: return null
    return NoteVersionEntity(
        id = id,
        noteId = noteId,
        parentVersionId = payload.text("parent_version_id"),
        deviceId = payload.text("device_id") ?: return null,
        kind = payload.kind() ?: return null,
        title = payload.text("title"),
        body = payload.text("body"),
        checklistItems = payload.items().getOrElse { return null },
        createdAt = payload.time("created_at") ?: return null,
        receivedAt = receivedAt,
    )
}

internal fun pulledDraft(payload: JsonObject): DraftEntity? = DraftEntity(
    noteId = payload.text("note_id") ?: return null,
    deviceId = payload.text("device_id") ?: return null,
    baseVersionId = payload.text("base_version_id"),
    kind = payload.kind() ?: return null,
    title = payload.text("title"),
    body = payload.text("body"),
    checklistItems = payload.items().getOrElse { return null },
    updatedAt = payload.time("updated_at") ?: return null,
)

internal fun pulledTick(payload: JsonObject): ChecklistTickEntity? = ChecklistTickEntity(
    noteId = payload.text("note_id") ?: return null,
    itemId = payload.text("item_id") ?: return null,
    ticked = payload.flag("ticked") ?: return null,
    updatedAt = payload.time("updated_at") ?: return null,
)

internal fun pulledConflict(payload: JsonObject): ConflictEntity? = ConflictEntity(
    id = payload.text("id") ?: return null,
    noteId = payload.text("note_id") ?: return null,
    mergedVersionId = payload.text("merged_version_id") ?: return null,
    conflictingVersionId = payload.text("conflicting_version_id") ?: return null,
    detectedAt = payload.time("detected_at") ?: return null,
    resolvedAt = payload.optionalTime("resolved_at").getOrElse { return null },
    chosenVersionId = payload.text("chosen_version_id"),
)

internal fun pulledHistory(payload: JsonObject): HistoryEventEntity? {
    val type = payload.text("type")?.let { t -> HistoryEventType.entries.firstOrNull { it.value == t } } ?: return null
    return HistoryEventEntity(
        id = payload.text("id") ?: return null,
        noteId = payload.text("note_id") ?: return null,
        deviceId = payload.text("device_id"),
        type = type,
        payload = payload["payload"] as? JsonObject,
        occurredAt = payload.time("occurred_at") ?: return null,
    )
}

internal fun pulledLabel(payload: JsonObject): LabelEntity? = LabelEntity(
    id = payload.text("id") ?: return null,
    userId = null,
    name = payload.text("name")?.takeIf { it.isNotEmpty() } ?: return null,
    updatedAt = payload.time("updated_at") ?: return null,
)

internal fun pulledNoteLabel(payload: JsonObject): NoteLabelEntity? = NoteLabelEntity(
    noteId = payload.text("note_id") ?: return null,
    labelId = payload.text("label_id") ?: return null,
    isRemoved = payload.flag("is_removed") ?: return null,
    updatedAt = payload.time("updated_at") ?: return null,
)

internal fun pulledReminder(payload: JsonObject): ReminderEntity? = ReminderEntity(
    noteId = payload.text("note_id") ?: return null,
    userId = null,
    fireAt = payload.time("fire_at") ?: return null,
    repeatInterval = payload.text("repeat_interval"),
    lastFiredAt = payload.optionalTime("last_fired_at").getOrElse { return null },
    dismissedAt = payload.optionalTime("dismissed_at").getOrElse { return null },
    pushSentAt = null,
    updatedAt = payload.time("updated_at") ?: return null,
)
