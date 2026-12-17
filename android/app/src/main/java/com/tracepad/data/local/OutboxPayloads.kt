package com.tracepad.data.local

import com.tracepad.domain.ChecklistItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

// Outbox payloads, already in the shape of the contract's *Payload schemas (contract/openapi.yaml):
// snake_case keys and ISO 8601 timestamps. Sync can send them as they are.

private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun time(value: Instant?): JsonElement = value?.let { JsonPrimitive(it.toString()) } ?: JsonNull

private fun items(value: List<ChecklistItem>?): JsonElement = value?.let { list ->
    JsonArray(
        list.map {
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(it.id),
                    "text" to JsonPrimitive(it.text),
                    "position" to JsonPrimitive(it.position),
                ),
            )
        },
    )
} ?: JsonNull

/** NotePayload. */
internal fun notePayload(note: NoteEntity): JsonObject = JsonObject(
    mapOf(
        "id" to JsonPrimitive(note.id),
        "current_version_id" to text(note.currentVersionId),
        "is_pinned" to JsonPrimitive(note.isPinned),
        "is_archived" to JsonPrimitive(note.isArchived),
        "color" to text(note.color),
        "trashed_at" to time(note.trashedAt),
        "created_at" to time(note.createdAt),
        "updated_at" to time(note.updatedAt),
    ),
)

/** VersionPayload. */
internal fun versionPayload(version: NoteVersionEntity): JsonObject = JsonObject(
    mapOf(
        "id" to JsonPrimitive(version.id),
        "note_id" to JsonPrimitive(version.noteId),
        "parent_version_id" to text(version.parentVersionId),
        "device_id" to JsonPrimitive(version.deviceId),
        "kind" to JsonPrimitive(version.kind.value),
        "title" to text(version.title),
        "body" to text(version.body),
        "checklist_items" to items(version.checklistItems),
        "created_at" to time(version.createdAt),
    ),
)

/** DraftPayload. */
internal fun draftPayload(draft: DraftEntity): JsonObject = JsonObject(
    mapOf(
        "note_id" to JsonPrimitive(draft.noteId),
        "device_id" to JsonPrimitive(draft.deviceId),
        "base_version_id" to text(draft.baseVersionId),
        "kind" to JsonPrimitive(draft.kind.value),
        "title" to text(draft.title),
        "body" to text(draft.body),
        "checklist_items" to items(draft.checklistItems),
        "updated_at" to time(draft.updatedAt),
    ),
)

/** A draft delete names the draft's key: one note, one device. */
internal fun draftKeyPayload(noteId: String, deviceId: String): JsonObject = JsonObject(
    mapOf("note_id" to JsonPrimitive(noteId), "device_id" to JsonPrimitive(deviceId)),
)

/** A purge names the note. */
internal fun purgePayload(noteId: String): JsonObject = JsonObject(mapOf("id" to JsonPrimitive(noteId)))

/** TickPayload. */
internal fun tickPayload(tick: ChecklistTickEntity): JsonObject = JsonObject(
    mapOf(
        "note_id" to JsonPrimitive(tick.noteId),
        "item_id" to JsonPrimitive(tick.itemId),
        "ticked" to JsonPrimitive(tick.ticked),
        "updated_at" to time(tick.updatedAt),
    ),
)

/** LabelPayload. */
internal fun labelPayload(label: LabelEntity): JsonObject = JsonObject(
    mapOf(
        "id" to JsonPrimitive(label.id),
        "name" to JsonPrimitive(label.name),
        "updated_at" to time(label.updatedAt),
    ),
)

/** A label delete names the label. */
internal fun labelKeyPayload(labelId: String): JsonObject = JsonObject(mapOf("id" to JsonPrimitive(labelId)))

/** NoteLabelPayload. */
internal fun noteLabelPayload(link: NoteLabelEntity): JsonObject = JsonObject(
    mapOf(
        "note_id" to JsonPrimitive(link.noteId),
        "label_id" to JsonPrimitive(link.labelId),
        "is_removed" to JsonPrimitive(link.isRemoved),
        "updated_at" to time(link.updatedAt),
    ),
)

/** ConflictPayload. A device sends it only to pick a version. */
internal fun conflictPayload(conflict: ConflictEntity): JsonObject = JsonObject(
    mapOf(
        "id" to JsonPrimitive(conflict.id),
        "note_id" to JsonPrimitive(conflict.noteId),
        "merged_version_id" to JsonPrimitive(conflict.mergedVersionId),
        "conflicting_version_id" to JsonPrimitive(conflict.conflictingVersionId),
        "detected_at" to time(conflict.detectedAt),
        "resolved_at" to time(conflict.resolvedAt),
        "chosen_version_id" to text(conflict.chosenVersionId),
    ),
)

/** The payload of a label_added or label_removed history entry. */
internal fun labelEventPayload(labelId: String): JsonObject = JsonObject(mapOf("label_id" to JsonPrimitive(labelId)))

/** The payload of a ticked or unticked history entry. */
internal fun tickEventPayload(itemId: String): JsonObject = JsonObject(mapOf("item_id" to JsonPrimitive(itemId)))

/** ReminderPayload. `push_sent_at` is the server's and is not sent. */
internal fun reminderPayload(reminder: ReminderEntity): JsonObject = JsonObject(
    mapOf(
        "note_id" to JsonPrimitive(reminder.noteId),
        "fire_at" to time(reminder.fireAt),
        "repeat_interval" to text(reminder.repeatInterval),
        "last_fired_at" to time(reminder.lastFiredAt),
        "dismissed_at" to time(reminder.dismissedAt),
        "updated_at" to time(reminder.updatedAt),
    ),
)

/** A reminder delete names the note. */
internal fun reminderKeyPayload(noteId: String): JsonObject = JsonObject(mapOf("note_id" to JsonPrimitive(noteId)))

/** The payload of a reminder_set, reminder_changed or reminder_removed history entry. */
internal fun reminderEventPayload(fireAt: Instant): JsonObject = JsonObject(mapOf("fire_at" to time(fireAt)))
