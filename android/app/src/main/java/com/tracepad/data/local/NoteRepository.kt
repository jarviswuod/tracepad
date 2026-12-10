package com.tracepad.data.local

import androidx.room.withTransaction
import com.tracepad.domain.BoardKey
import com.tracepad.domain.BoardSort
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteContent
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import com.tracepad.domain.TextContent
import com.tracepad.domain.VersionDecision
import com.tracepad.domain.daysLeftInTrash
import com.tracepad.domain.decideContentCut
import com.tracepad.domain.isTrashExpired
import com.tracepad.domain.normalizeChecklistItems
import com.tracepad.domain.normalizeField
import com.tracepad.domain.orderBoard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

// Notes, versions, drafts, history and trash on the device. The same rules as web/src/data/notes.ts,
// history.ts and trash.ts. Every change and its outbox rows are written in one Room transaction.

sealed interface CommitResult {
    /** A brand-new note with nothing in it: no note is made. */
    data object Discard : CommitResult

    /** The text matches the opened version: no version. */
    data object Unchanged : CommitResult

    data class Cut(val versionId: String) : CommitResult
}

/** A note and its current text. */
data class ListedNote(
    val note: NoteEntity,
    val version: NoteVersionEntity,
)

sealed interface BoardView {
    data object Notes : BoardView

    data object Reminders : BoardView

    data object Archive : BoardView

    data object Trash : BoardView

    data class Label(val labelId: String) : BoardView
}

data class CardLabel(
    val id: String,
    val name: String,
)

data class BoardCard(
    val note: NoteEntity,
    val version: NoteVersionEntity,
    /** Days left out of 30. Set only on the trash view. */
    val daysLeft: Int?,
    /** Active labels on this note, by name. */
    val labels: List<CardLabel>,
)

/**
 * What the editor opens with. [draft] is this device's unsaved draft of the note, if any.
 * [base] is the version edits build on: the draft's base when there is a draft, else the current version.
 */
data class OpenedNote(
    val note: NoteEntity?,
    val base: NoteVersionEntity?,
    val draft: DraftEntity?,
)

data class NoteHistory(
    val versions: List<NoteVersionEntity>,
    val events: List<HistoryEventEntity>,
)

/** The tables the board reads. A write to any of them refreshes the board. */
private val BOARD_TABLES = arrayOf("notes", "note_versions", "labels", "note_labels", "reminders", "outbox")

class NoteRepository(
    private val db: TracepadDatabase,
    private val clock: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val notes get() = db.noteDao()
    private val outbox get() = db.outboxDao()

    private val deviceLock = Mutex()
    private var cachedDeviceId: String? = null
    private val recoveryLock = Mutex()

    /** Room keeps milliseconds, so times are cut to milliseconds before they are stored. */
    private fun now(): Instant = clock().truncatedTo(ChronoUnit.MILLIS)

    /** This device's id, stored in local sync state. Made on first use, including while signed out. */
    suspend fun deviceId(): String = deviceLock.withLock {
        cachedDeviceId ?: run {
            val stored = db.localSyncStateDao().getFirst()?.deviceId
            val id = stored ?: newId().also {
                db.localSyncStateDao().upsert(
                    LocalSyncStateEntity(deviceId = it, userId = null, bookmark = 0, lastSyncAt = null),
                )
            }
            cachedDeviceId = id
            id
        }
    }

    /** Emits once at start and again after any write to the tables the board reads. */
    fun boardChanges(): Flow<Unit> = db.invalidationTracker.createFlow(*BOARD_TABLES).map { }

    // ---- Drafts and versions ----

    /**
     * Upsert this device's draft and queue one outbox row, in place of any unsent copy.
     * A draft may exist before the note row: the note is made only when a version is cut.
     * An identical draft queues nothing.
     */
    suspend fun saveDraft(noteId: String, deviceId: String, baseVersionId: String?, content: NoteContent) {
        val stored = storedContent(content)
        db.withTransaction {
            val existing = notes.getDraft(noteId, deviceId)
            if (existing != null &&
                existing.baseVersionId == baseVersionId &&
                existing.kind == stored.kind &&
                existing.title == stored.title &&
                existing.body == stored.body &&
                existing.checklistItems == stored.checklistItems
            ) {
                return@withTransaction
            }
            val at = now()
            val draft = DraftEntity(
                noteId = noteId,
                deviceId = deviceId,
                baseVersionId = baseVersionId,
                kind = stored.kind,
                title = stored.title,
                body = stored.body,
                checklistItems = stored.checklistItems,
                updatedAt = at,
            )
            notes.upsertDraft(draft)
            dropPendingDraftRows(noteId, deviceId)
            queue(
                EntityType.DRAFT, noteId, if (existing == null) ChangeOp.CREATE else ChangeOp.UPDATE,
                draftPayload(draft), at, userId = null,
            )
        }
    }

    /**
     * Remove this device's draft and any unsent copy of it. A delete row is queued only when a draft
     * was removed and its note exists: a note with no row has never reached the server, nor its draft.
     */
    suspend fun clearDraft(noteId: String, deviceId: String) {
        db.withTransaction {
            val removed = notes.deleteDraft(noteId, deviceId)
            dropPendingDraftRows(noteId, deviceId)
            if (removed > 0 && notes.getNote(noteId) != null) {
                queue(EntityType.DRAFT, noteId, ChangeOp.DELETE, draftKeyPayload(noteId, deviceId), now(), null)
            }
        }
    }

    /**
     * Leave the note or press Ctrl+S. Discard, keep, or cut a version. A cut writes the version,
     * the note's current pointer and its outbox rows in one transaction, and drops this device's draft.
     */
    suspend fun commit(
        noteId: String,
        deviceId: String,
        openedVersionId: String?,
        opened: NoteContent,
        next: NoteContent,
    ): CommitResult = when (val decision = decideContentCut(openedVersionId, opened, next)) {
        VersionDecision.Discard -> {
            clearDraft(noteId, deviceId)
            CommitResult.Discard
        }
        VersionDecision.Unchanged -> {
            clearDraft(noteId, deviceId)
            CommitResult.Unchanged
        }
        is VersionDecision.Cut -> CommitResult.Cut(cutVersion(noteId, deviceId, decision.parentVersionId, next))
    }

    /**
     * Write the version, point the note at it, remove this device's draft, and queue the version row,
     * plus the note row when the note is new. When an existing note had a draft, a draft delete follows,
     * so the draft goes on every device.
     */
    private suspend fun cutVersion(
        noteId: String,
        deviceId: String,
        parentVersionId: String?,
        content: NoteContent,
    ): String {
        val versionId = newId()
        db.withTransaction {
            val at = now()
            val existing = notes.getNote(noteId)
            val stored = storedContent(content)
            val version = NoteVersionEntity(
                id = versionId,
                noteId = noteId,
                parentVersionId = parentVersionId,
                deviceId = deviceId,
                kind = stored.kind,
                title = stored.title,
                body = stored.body,
                checklistItems = stored.checklistItems,
                createdAt = at,
                receivedAt = null,
            )
            val note = existing?.copy(currentVersionId = versionId, updatedAt = at) ?: NoteEntity(
                id = noteId,
                userId = null,
                currentVersionId = versionId,
                isPinned = false,
                isArchived = false,
                color = null,
                trashedAt = null,
                sortPosition = null,
                createdAt = at,
                updatedAt = at,
                serverUpdatedAt = null,
            )
            val hadDraft = notes.getDraft(noteId, deviceId) != null
            notes.insertVersion(version)
            notes.upsertNote(note)
            notes.deleteDraft(noteId, deviceId)
            dropPendingDraftRows(noteId, deviceId)
            queue(EntityType.VERSION, versionId, ChangeOp.CREATE, versionPayload(version), at, note.userId)
            // An edit sends only the version: its parent link moves the pointer on the server.
            if (existing == null) {
                queue(EntityType.NOTE, noteId, ChangeOp.CREATE, notePayload(note), at, note.userId)
            }
            if (hadDraft && existing != null) {
                queue(EntityType.DRAFT, noteId, ChangeOp.DELETE, draftKeyPayload(noteId, deviceId), at, null)
            }
        }
        return versionId
    }

    /**
     * Startup recovery, before the board shows. Each of this device's leftover drafts is committed
     * the same way as leaving the note (empty, unchanged, parent, outbox), which removes the draft.
     * Drafts from other devices stay.
     */
    suspend fun recoverLeftoverDrafts() {
        recoveryLock.withLock {
            val deviceId = deviceId()
            for (draft in notes.getDraftsForDevice(deviceId)) {
                commit(
                    noteId = draft.noteId,
                    deviceId = deviceId,
                    openedVersionId = draft.baseVersionId,
                    opened = openedContent(draft.baseVersionId),
                    next = draftContent(draft),
                )
            }
        }
    }

    /** Startup. Expired trash goes first, so a leftover draft cannot bring back a note past 30 days. */
    suspend fun startupLocalCleanup() {
        purgeExpiredTrash()
        recoverLeftoverDrafts()
    }

    // ---- Reading ----

    /** The note, the version edits build on, and this device's draft of it. Every part may be missing. */
    suspend fun openNote(noteId: String, deviceId: String): OpenedNote {
        val note = notes.getNote(noteId)
        val draft = notes.getDraft(noteId, deviceId)
        val baseId = if (draft != null) draft.baseVersionId else note?.currentVersionId
        return OpenedNote(note = note, base = baseId?.let { notes.getVersion(it) }, draft = draft)
    }

    /** The note and its current text, or null when either row is missing. */
    suspend fun getListedNote(noteId: String): ListedNote? {
        val note = notes.getNote(noteId) ?: return null
        val version = note.currentVersionId?.let { notes.getVersion(it) } ?: return null
        return ListedNote(note, version)
    }

    suspend fun getVersion(versionId: String): NoteVersionEntity? = notes.getVersion(versionId)

    /** Versions and history entries of one note. */
    suspend fun listNoteHistory(noteId: String): NoteHistory =
        NoteHistory(versions = notes.getVersions(noteId), events = db.historyDao().getForNote(noteId))

    /** Labels for the side menu, by name. */
    suspend fun listLabels(): List<LabelEntity> =
        db.labelDao().getAllLabels().sortedWith(compareBy<LabelEntity> { it.name.lowercase() }.thenBy { it.id })

    /**
     * Pinned first, then recently edited or newest created. Notes hides archived and trashed notes.
     * Archive is archived only. A label includes archived notes. Reminders are notes with a reminder.
     * Trash is trashed notes only, with days left out of 30. Notes without a current version are skipped.
     */
    suspend fun listBoard(view: BoardView, sort: BoardSort): List<BoardCard> {
        val at = now()
        val labels = db.labelDao().getAllLabels().associate { it.id to it.name }
        val links = db.labelDao().getAllNoteLabels().filter { !it.isRemoved }
        val chips = links
            .mapNotNull { link -> labels[link.labelId]?.let { link.noteId to CardLabel(link.labelId, it) } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.sortedWith(compareBy<CardLabel> { it.name.lowercase() }.thenBy { it.id }) }
        val labelNotes = (view as? BoardView.Label)?.let { label ->
            links.filter { it.labelId == label.labelId }.map { it.noteId }.toSet()
        }
        val reminderNotes = if (view == BoardView.Reminders) db.reminderDao().getAll().map { it.noteId }.toSet() else null

        val matching = notes.getAllNotes().filter { note ->
            val trashed = note.trashedAt != null
            when (view) {
                BoardView.Notes -> !trashed && !note.isArchived
                BoardView.Archive -> !trashed && note.isArchived
                BoardView.Trash -> trashed
                is BoardView.Label -> !trashed && labelNotes.orEmpty().contains(note.id)
                BoardView.Reminders -> !trashed && reminderNotes.orEmpty().contains(note.id)
            }
        }
        val ordered = orderBoard(matching, sort) { BoardKey(it.id, it.isPinned, it.createdAt, it.updatedAt) }
        return ordered.mapNotNull { note ->
            val version = note.currentVersionId?.let { notes.getVersion(it) } ?: return@mapNotNull null
            BoardCard(
                note = note,
                version = version,
                daysLeft = if (view == BoardView.Trash) note.trashedAt?.let { daysLeftInTrash(it, at) } else null,
                labels = chips[note.id].orEmpty(),
            )
        }
    }

    /** True when this note still has rows the server has not accepted. */
    suspend fun noteHasPendingOutbox(noteId: String): Boolean =
        outbox.getAllPending().any { it.entityId == noteId || it.payload.noteId() == noteId }

    // ---- Archive and trash ----

    /** Archive or unarchive. One history entry and one note outbox row. No version is cut. */
    suspend fun setArchived(noteId: String, archived: Boolean, deviceId: String): Boolean =
        changeNote(noteId, deviceId, if (archived) HistoryEventType.ARCHIVED else HistoryEventType.UNARCHIVED) {
            if (it.isArchived == archived) null else it.copy(isArchived = archived)
        }

    /** Set `trashed_at`. Pin, archive, color and the current version stay as they are. */
    suspend fun moveToTrash(noteId: String, deviceId: String): Boolean {
        val at = now()
        return changeNote(noteId, deviceId, HistoryEventType.TRASHED, at) {
            if (it.trashedAt != null) null else it.copy(trashedAt = at)
        }
    }

    /** Clear `trashed_at`. The note returns archived or not, pinned or not, with the same color. */
    suspend fun restoreFromTrash(noteId: String, deviceId: String): Boolean =
        changeNote(noteId, deviceId, HistoryEventType.RESTORED) {
            if (it.trashedAt == null) null else it.copy(trashedAt = null)
        }

    /** Remove one trashed note and every row that belongs to it. Asking first is the screen's job. */
    suspend fun deleteNoteForever(noteId: String): Boolean {
        if (notes.getNote(noteId)?.trashedAt == null) return false
        return removeTrashed(now()) { it.id == noteId } == 1
    }

    /** Delete forever, for every note in the trash. */
    suspend fun emptyTrash(): Int = removeTrashed(now()) { true }

    /** Notes trashed more than 30 days ago are removed on this device. The outbox tells the server later. */
    suspend fun purgeExpiredTrash(): Int {
        val at = now()
        return removeTrashed(at) { note -> note.trashedAt?.let { isTrashExpired(it, at) } == true }
    }

    /**
     * Change one note field with its history entry and one note outbox row, in one transaction.
     * [apply] returns null when the note is already in that state. A missing note is left alone.
     */
    private suspend fun changeNote(
        noteId: String,
        deviceId: String,
        type: HistoryEventType,
        at: Instant = now(),
        apply: (NoteEntity) -> NoteEntity?,
    ): Boolean = db.withTransaction {
        val existing = notes.getNote(noteId) ?: return@withTransaction false
        val note = apply(existing) ?: return@withTransaction false
        notes.upsertNote(note)
        db.historyDao().upsert(
            HistoryEventEntity(
                id = newId(), noteId = noteId, deviceId = deviceId, type = type, payload = null, occurredAt = at,
            ),
        )
        queue(EntityType.NOTE, noteId, ChangeOp.UPDATE, notePayload(note), at, note.userId)
        true
    }

    private suspend fun removeTrashed(at: Instant, include: (NoteEntity) -> Boolean): Int = db.withTransaction {
        var removed = 0
        for (note in notes.getTrashedNotes()) {
            if (!include(note)) continue
            notes.deleteVersions(note.id)
            notes.deleteTicks(note.id)
            notes.deleteDrafts(note.id)
            db.conflictDao().deleteForNote(note.id)
            db.historyDao().deleteForNote(note.id)
            db.labelDao().deleteNoteLabels(note.id)
            db.reminderDao().delete(note.id)
            notes.deleteNote(note.id)
            queue(EntityType.NOTE, note.id, ChangeOp.PURGE, purgePayload(note.id), at, note.userId)
            removed += 1
        }
        removed
    }

    // ---- Helpers ----

    private suspend fun queue(
        entityType: EntityType,
        entityId: String,
        op: ChangeOp,
        payload: JsonObject,
        at: Instant,
        userId: String?,
    ) {
        outbox.insert(
            OutboxEntity(
                id = newId(), userId = userId, entityType = entityType, entityId = entityId, op = op,
                payload = payload, createdAt = at, status = OutboxStatus.PENDING, attempts = 0, lastError = null,
            ),
        )
    }

    /** Only the newest copy of a draft needs to reach the server, and a draft that became a version needs none. */
    private suspend fun dropPendingDraftRows(noteId: String, deviceId: String) {
        for (row in outbox.getAllPending()) {
            if (row.entityType == EntityType.DRAFT && row.entityId == noteId && row.payload.deviceId() == deviceId) {
                outbox.delete(row.id)
            }
        }
    }

    /** The version a draft started from. A new note has none, so the opened text is empty. */
    private suspend fun openedContent(versionId: String?): NoteContent =
        versionId?.let { notes.getVersion(it) }?.let(::versionContent) ?: TextContent(title = null, body = null)
}

private data class StoredContent(
    val kind: NoteKind,
    val title: String?,
    val body: String?,
    val checklistItems: List<ChecklistItem>?,
)

/** Empty fields are stored as null. A checklist keeps its items in position order and no body. */
private fun storedContent(content: NoteContent): StoredContent = when (content) {
    is TextContent -> StoredContent(NoteKind.TEXT, normalizeField(content.title), normalizeField(content.body), null)
    is ChecklistContent ->
        StoredContent(NoteKind.CHECKLIST, normalizeField(content.title), null, normalizeChecklistItems(content.items))
}

fun versionContent(version: NoteVersionEntity): NoteContent = when (version.kind) {
    NoteKind.TEXT -> TextContent(title = version.title, body = version.body)
    NoteKind.CHECKLIST -> ChecklistContent(title = version.title, items = version.checklistItems.orEmpty())
}

fun draftContent(draft: DraftEntity): NoteContent = when (draft.kind) {
    NoteKind.TEXT -> TextContent(title = draft.title, body = draft.body)
    NoteKind.CHECKLIST -> ChecklistContent(title = draft.title, items = draft.checklistItems.orEmpty())
}

private fun JsonObject.noteId(): String? = get("note_id")?.jsonPrimitive?.contentOrNull

private fun JsonObject.deviceId(): String? = get("device_id")?.jsonPrimitive?.contentOrNull
