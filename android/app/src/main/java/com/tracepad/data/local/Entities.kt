package com.tracepad.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import kotlinx.serialization.json.JsonObject
import java.time.Instant

// The device copies of the tables in docs/Tracepad-Schema.md (sections 3 to 5),
// plus the device-only `outbox` and `local_sync_state` (section 8).
// Table and column names match the schema. Ids are UUID text made on the device.
// A device holds one user's rows, and guest rows have no user yet, so `user_id` is
// nullable and the schema's (user_id, ...) indexes drop it, as on the web.
// There are no foreign keys: pulled rows can arrive before the rows they point to.

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["is_pinned", "updated_at"], name = "notes_board_idx"),
        Index(value = ["created_at"], name = "notes_created_idx"),
        Index(value = ["trashed_at"], name = "notes_trash_idx"),
    ],
)
data class NoteEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "user_id") val userId: String?,
    @ColumnInfo(name = "current_version_id") val currentVersionId: String?,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean,
    val color: String?,
    @ColumnInfo(name = "trashed_at") val trashedAt: Instant?,
    @ColumnInfo(name = "sort_position") val sortPosition: Double?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    /** Server receive time; null until the server has accepted the note. */
    @ColumnInfo(name = "server_updated_at") val serverUpdatedAt: Instant?,
)

/** Never changed after it is written. */
@Entity(
    tableName = "note_versions",
    indices = [Index(value = ["note_id", "created_at"], name = "note_versions_note_idx")],
)
data class NoteVersionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "parent_version_id") val parentVersionId: String?,
    @ColumnInfo(name = "device_id") val deviceId: String,
    val kind: NoteKind,
    val title: String?,
    val body: String?,
    @ColumnInfo(name = "checklist_items") val checklistItems: List<ChecklistItem>?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    /** Server receive time; null until the server has accepted the version. */
    @ColumnInfo(name = "received_at") val receivedAt: Instant?,
)

@Entity(tableName = "checklist_ticks", primaryKeys = ["note_id", "item_id"])
data class ChecklistTickEntity(
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "item_id") val itemId: String,
    val ticked: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** One draft per note per device. */
@Entity(
    tableName = "drafts",
    primaryKeys = ["note_id", "device_id"],
    indices = [Index(value = ["device_id"], name = "drafts_device_idx")],
)
data class DraftEntity(
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "base_version_id") val baseVersionId: String?,
    val kind: NoteKind,
    val title: String?,
    val body: String?,
    @ColumnInfo(name = "checklist_items") val checklistItems: List<ChecklistItem>?,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

@Entity(
    tableName = "conflicts",
    indices = [Index(value = ["note_id"], name = "conflicts_note_idx")],
)
data class ConflictEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "merged_version_id") val mergedVersionId: String,
    @ColumnInfo(name = "conflicting_version_id") val conflictingVersionId: String,
    @ColumnInfo(name = "detected_at") val detectedAt: Instant,
    @ColumnInfo(name = "resolved_at") val resolvedAt: Instant?,
    @ColumnInfo(name = "chosen_version_id") val chosenVersionId: String?,
)

@Entity(
    tableName = "history_events",
    indices = [Index(value = ["note_id", "occurred_at"], name = "history_events_note_idx")],
)
data class HistoryEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "note_id") val noteId: String,
    /** Null for server jobs such as auto-archive. */
    @ColumnInfo(name = "device_id") val deviceId: String?,
    val type: HistoryEventType,
    val payload: JsonObject?,
    @ColumnInfo(name = "occurred_at") val occurredAt: Instant,
)

@Entity(tableName = "labels")
data class LabelEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "user_id") val userId: String?,
    val name: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** Removal is a flag so an offline add or remove can follow "later wins". */
@Entity(
    tableName = "note_labels",
    primaryKeys = ["note_id", "label_id"],
    indices = [Index(value = ["label_id"], name = "note_labels_label_idx")],
)
data class NoteLabelEntity(
    @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "label_id") val labelId: String,
    @ColumnInfo(name = "is_removed") val isRemoved: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** At most one per note. */
@Entity(
    tableName = "reminders",
    indices = [Index(value = ["fire_at"], name = "reminders_due_idx")],
)
data class ReminderEntity(
    @PrimaryKey @ColumnInfo(name = "note_id") val noteId: String,
    @ColumnInfo(name = "user_id") val userId: String?,
    @ColumnInfo(name = "fire_at") val fireAt: Instant,
    /** ISO 8601 duration such as P1D, as in the API contract. Null means one-time. */
    @ColumnInfo(name = "repeat_interval") val repeatInterval: String?,
    @ColumnInfo(name = "last_fired_at") val lastFiredAt: Instant?,
    @ColumnInfo(name = "dismissed_at") val dismissedAt: Instant?,
    @ColumnInfo(name = "push_sent_at") val pushSentAt: Instant?,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** `id` becomes change_log.row_id on the server. */
@Entity(
    tableName = "outbox",
    indices = [Index(value = ["status", "created_at"], name = "outbox_status_idx")],
)
data class OutboxEntity(
    @PrimaryKey val id: String,
    /** Empty while signed out; filled in at first sign-in. */
    @ColumnInfo(name = "user_id") val userId: String?,
    @ColumnInfo(name = "entity_type") val entityType: EntityType,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val op: ChangeOp,
    val payload: JsonObject,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    val status: OutboxStatus,
    val attempts: Int,
    @ColumnInfo(name = "last_error") val lastError: String?,
)

/**
 * The names of the other devices of this account, for "Laptop is editing" and "Edited on Phone".
 * The device copy of `devices` keeps only `id` and `name`, as on the web: the rest is the server's.
 * Filled in from the `device_name` of pulled rows.
 */
@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
)

/** One row per device. Mirrors the device's `sync_state` row on the server. */
@Entity(tableName = "local_sync_state")
data class LocalSyncStateEntity(
    @PrimaryKey @ColumnInfo(name = "device_id") val deviceId: String,
    /** The signed-in user; empty while signed out. */
    @ColumnInfo(name = "user_id") val userId: String?,
    /** Last change_log.seq pulled. */
    val bookmark: Long,
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Instant?,
)
