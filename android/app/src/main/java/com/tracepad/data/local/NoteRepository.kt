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
import com.tracepad.domain.SearchOptions
import com.tracepad.domain.SearchableNote
import com.tracepad.domain.TextContent
import com.tracepad.domain.VersionDecision
import com.tracepad.domain.daysLeftInTrash
import com.tracepad.domain.decideContentCut
import com.tracepad.domain.isTrashExpired
import com.tracepad.domain.normalizeChecklistItems
import com.tracepad.domain.normalizeField
import com.tracepad.domain.orderBoard
import com.tracepad.domain.searchNotes
import com.tracepad.domain.VersionLink
import com.tracepad.domain.editedAfterTrash
import com.tracepad.domain.openConflict
import com.tracepad.domain.parentsOf
import com.tracepad.domain.pointerAfterPick
import com.tracepad.domain.refusalForFireAt
import com.tracepad.domain.reminderHasFired
import com.tracepad.domain.reminderIsPaused
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    /** Ids of the ticked checklist items. Empty for a text note. */
    val tickedItemIds: Set<String>,
    /** The open conflict behind the card's badge. Null when there is none. */
    val conflictId: String? = null,
    /** Trash view only: the device whose edit reached the server after the note was trashed. */
    val editedAfterTrashBy: String? = null,
    /** That device's name, when this device knows it. */
    val editedAfterTrashByName: String? = null,
)

/** Another device's draft of a note, with that device's name when this device knows it. */
data class OtherDraft(
    val draft: DraftEntity,
    val deviceName: String?,
)

/** A note's open conflict with both versions. */
data class ConflictCompare(
    val conflict: ConflictEntity,
    val note: NoteEntity,
    /** The edit that reached the server first, current now. */
    val merged: NoteVersionEntity,
    /** The edit that arrived later, behind the badge. */
    val conflicting: NoteVersionEntity,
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

sealed interface SetReminderResult {
    /** [changed] is false when the note already had this time. */
    data class Saved(val changed: Boolean) : SetReminderResult

    /** "Pick a future time." Nothing was written. */
    data object PastTime : SetReminderResult

    /** The note has no row yet, or is gone. */
    data object NoNote : SetReminderResult
}

/** One reminder with what the alarms need: whether it is paused, and the note's title for the notification. */
data class ReminderWatch(
    val noteId: String,
    val fireAt: Instant,
    val lastFiredAt: Instant?,
    /** The note is trashed or missing. */
    val paused: Boolean,
    val title: String?,
)

/** The tables the board reads. A write to any of them refreshes the board. */
private val BOARD_TABLES =
    arrayOf("notes", "note_versions", "labels", "note_labels", "reminders", "outbox", "conflicts", "checklist_ticks")

class NoteRepository(
    private val db: TracepadDatabase,
    private val clock: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val notes get() = db.noteDao()
    private val outbox get() = db.outboxDao()

    /** The same database, for [SyncRepository]. */
    val database: TracepadDatabase get() = db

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

    /** Emits once at start and after drafts or device names change, for "Laptop is editing". */
    fun draftChanges(): Flow<Unit> = db.invalidationTracker.createFlow("drafts", "devices").map { }

    /** Emits once at start and after any outbox write, so the saving dot learns when a note has synced. */
    fun outboxChanges(): Flow<Unit> = db.invalidationTracker.createFlow("outbox").map { }

    private val queuedChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Emits after a change is queued in the outbox, drafts included, so sync can run soon after each save.
     * Sync's own writes to the outbox (marking rows sent) don't emit.
     */
    val queued: SharedFlow<Unit> = queuedChanges.asSharedFlow()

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
        val chips = chipsByNote()
        val labelNotes = (view as? BoardView.Label)?.let { label ->
            chips.filterValues { list -> list.any { it.id == label.labelId } }.keys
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
        val conflicts = openConflictsByNote()
        // A trash that this device hasn't sent yet is not known to the server, so no edit can be after it.
        val unsent = if (view == BoardView.Trash) {
            outbox.getAllPending().filter { it.entityType == EntityType.NOTE }.map { it.entityId }.toSet()
        } else {
            null
        }
        return ordered.mapNotNull { note ->
            val version = note.currentVersionId?.let { notes.getVersion(it) } ?: return@mapNotNull null
            val editedBy = if (unsent != null && note.id !in unsent &&
                editedAfterTrash(note.trashedAt, note.serverUpdatedAt, version.receivedAt)
            ) {
                version.deviceId
            } else {
                null
            }
            BoardCard(
                note = note,
                version = version,
                daysLeft = if (view == BoardView.Trash) note.trashedAt?.let { daysLeftInTrash(it, at) } else null,
                labels = chips[note.id].orEmpty(),
                tickedItemIds = cardTicks(note.id, version),
                conflictId = conflicts[note.id],
                editedAfterTrashBy = editedBy,
                editedAfterTrashByName = editedBy?.let { db.deviceDao().get(it)?.name },
            )
        }
    }

    /** The open conflict of each note that has one: the newest still open. */
    private suspend fun openConflictsByNote(): Map<String, String> =
        db.conflictDao().getOpen().groupBy { it.noteId }
            .mapNotNull { (noteId, list) -> openConflict(list.map { it.toDomain() })?.let { noteId to it.id } }
            .toMap()

    // ---- Draft sync and conflicts ----

    /**
     * Drafts of one note from the other devices, newest first. They are shown read-only: only the device
     * that typed a draft can turn it into a version.
     */
    suspend fun listOtherDrafts(noteId: String, deviceId: String): List<OtherDraft> =
        notes.getDraftsForNote(noteId)
            .filter { it.deviceId != deviceId }
            .map { OtherDraft(it, db.deviceDao().get(it.deviceId)?.name) }
            .sortedByDescending { it.draft.updatedAt }

    /** The note's open conflict with both versions, or null when there is none or a version is missing. */
    suspend fun getOpenConflict(noteId: String): ConflictCompare? {
        val conflictDomain = openConflict(db.conflictDao().getForNote(noteId).map { it.toDomain() }) ?: return null
        val conflict = db.conflictDao().get(conflictDomain.id) ?: return null
        val note = notes.getNote(noteId) ?: return null
        val merged = notes.getVersion(conflict.mergedVersionId) ?: return null
        val conflicting = notes.getVersion(conflict.conflictingVersionId) ?: return null
        return ConflictCompare(conflict, note, merged, conflicting)
    }

    /**
     * Pick one version of a conflict. One transaction: the conflict is resolved, the note points at the chosen
     * version (unless it already moved past it), one history entry, and one conflict outbox row, so the pick
     * reaches every device. Both versions stay in history. A resolved or missing conflict, or a version that is
     * not one of its two, is left alone.
     */
    suspend fun pickConflictVersion(conflictId: String, chosenVersionId: String, deviceId: String): Boolean =
        db.withTransaction {
            val conflict = db.conflictDao().get(conflictId) ?: return@withTransaction false
            if (conflict.resolvedAt != null) return@withTransaction false
            if (chosenVersionId != conflict.mergedVersionId && chosenVersionId != conflict.conflictingVersionId) {
                return@withTransaction false
            }
            val note = notes.getNote(conflict.noteId) ?: return@withTransaction false
            val at = now()
            val resolved = conflict.copy(resolvedAt = at, chosenVersionId = chosenVersionId)
            val parents = parentsOf(notes.getVersions(note.id).map { VersionLink(it.id, it.parentVersionId) })
            db.conflictDao().upsert(resolved)
            notes.upsertNote(note.copy(currentVersionId = pointerAfterPick(chosenVersionId, note.currentVersionId, parents)))
            addHistory(note.id, deviceId, HistoryEventType.CONFLICT_RESOLVED, payload = null, at = at)
            queue(EntityType.CONFLICT, resolved.id, ChangeOp.UPDATE, conflictPayload(resolved), at, note.userId)
            true
        }

    /**
     * Search with SQL `LIKE '%word%'`, case ignored, over the current title, body and checklist items.
     * Trash is left out. Archived notes count only when [includeArchived] is set, and are marked by the
     * caller from `note.isArchived`. A [labelId] keeps the search inside that label; null covers every note.
     * Cards come in board order, pinned first. A blank query matches nothing.
     */
    suspend fun searchBoard(query: String, includeArchived: Boolean, labelId: String?, sort: BoardSort): List<BoardCard> {
        val word = query.trim()
        if (word.isEmpty()) return emptyList()
        val ids = notes.searchNoteIds(
            pattern = likeContains(word),
            itemsPattern = likeContains(jsonStringContent(word)),
            includeArchived = includeArchived,
            labelId = labelId,
        )
        val chips = chipsByNote()
        val found = ids.mapNotNull { id -> getListedNote(id) }
        // LIKE on the items' JSON can hit a key or an item id, so each hit is checked against the item text.
        val searchable = found.map { listed ->
            SearchableNote(
                id = listed.note.id,
                isArchived = listed.note.isArchived,
                trashedAt = listed.note.trashedAt,
                labelIds = chips[listed.note.id].orEmpty().map { it.id },
                title = listed.version.title,
                body = listed.version.body,
                checklistItems = listed.version.checklistItems?.map { it.text },
            )
        }
        val matched = searchNotes(searchable, SearchOptions(word, includeArchived, labelId)).map { it.id }.toSet()
        val byId = found.filter { it.note.id in matched }.associateBy { it.note.id }
        val ordered = orderBoard(byId.values.map { it.note }, sort) { BoardKey(it.id, it.isPinned, it.createdAt, it.updatedAt) }
        val conflicts = openConflictsByNote()
        return ordered.map { note ->
            val version = byId.getValue(note.id).version
            BoardCard(
                note = note,
                version = version,
                daysLeft = null,
                labels = chips[note.id].orEmpty(),
                tickedItemIds = cardTicks(note.id, version),
                conflictId = conflicts[note.id],
            )
        }
    }

    suspend fun getNote(noteId: String): NoteEntity? = notes.getNote(noteId)

    /** Labels still on this note. A removed join stays in the database and is left out. */
    suspend fun listActiveLabelIds(noteId: String): Set<String> =
        db.labelDao().getNoteLabelsForNote(noteId).filter { !it.isRemoved }.map { it.labelId }.toSet()

    /** Ids of the ticked items. A missing row means the item is unticked. */
    suspend fun listTickedItemIds(noteId: String): Set<String> =
        notes.getTicks(noteId).filter { it.ticked }.map { it.itemId }.toSet()

    /** True when this note still has rows the server has not accepted. */
    suspend fun noteHasPendingOutbox(noteId: String): Boolean =
        outbox.getAllPending().any { it.entityId == noteId || it.payload.noteId() == noteId }

    // ---- Archive and trash ----

    /** Archive or unarchive. One history entry and one note outbox row. No version is cut. */
    suspend fun setArchived(noteId: String, archived: Boolean, deviceId: String): Boolean =
        changeNote(noteId, deviceId, if (archived) HistoryEventType.ARCHIVED else HistoryEventType.UNARCHIVED) {
            if (it.isArchived == archived) null else it.copy(isArchived = archived)
        }

    /** Pin or unpin. One history entry and one note outbox row. No version is cut. */
    suspend fun setPinned(noteId: String, pinned: Boolean, deviceId: String): Boolean =
        changeNote(noteId, deviceId, if (pinned) HistoryEventType.PINNED else HistoryEventType.UNPINNED) {
            if (it.isPinned == pinned) null else it.copy(isPinned = pinned)
        }

    /**
     * Change the card color and queue one note outbox row. Color is not a history event and cuts no version.
     * The same color, or a missing note, is left alone.
     */
    suspend fun setColor(noteId: String, color: String?): Boolean = db.withTransaction {
        val existing = notes.getNote(noteId) ?: return@withTransaction false
        if (existing.color == color) return@withTransaction false
        val note = existing.copy(color = color)
        notes.upsertNote(note)
        queue(EntityType.NOTE, noteId, ChangeOp.UPDATE, notePayload(note), now(), note.userId)
        true
    }

    // ---- Labels ----

    /**
     * A new label for the side menu. Blank names and names already used (case ignored) are refused.
     * No history entry: a label on its own is not a change to a note.
     */
    suspend fun createLabel(name: String, userId: String? = null): LabelEntity? {
        val clean = cleanLabelName(name) ?: return null
        return db.withTransaction {
            if (labelNameTaken(userId, clean, exceptId = null)) return@withTransaction null
            val label = LabelEntity(id = newId(), userId = userId, name = clean, updatedAt = now())
            db.labelDao().upsertLabel(label)
            queue(EntityType.LABEL, label.id, ChangeOp.CREATE, labelPayload(label), label.updatedAt, userId)
            label
        }
    }

    /**
     * Every note carrying the label shows the new name. No history entry per note.
     * Blank, missing and taken names are refused. The same name is left as it is.
     */
    suspend fun renameLabel(labelId: String, name: String): LabelEntity? {
        val clean = cleanLabelName(name) ?: return null
        return db.withTransaction {
            val current = db.labelDao().getLabel(labelId) ?: return@withTransaction null
            if (current.name == clean) return@withTransaction current
            if (labelNameTaken(current.userId, clean, exceptId = current.id)) return@withTransaction null
            val label = current.copy(name = clean, updatedAt = now())
            db.labelDao().upsertLabel(label)
            queue(EntityType.LABEL, label.id, ChangeOp.UPDATE, labelPayload(label), label.updatedAt, label.userId)
            label
        }
    }

    /**
     * Delete the label and its join rows. Notes stay, and no version is cut. Each note that still had
     * the label gets a label_removed entry. One label outbox row.
     */
    suspend fun deleteLabel(labelId: String, deviceId: String): Boolean = db.withTransaction {
        val label = db.labelDao().getLabel(labelId) ?: return@withTransaction false
        val at = now()
        for (link in db.labelDao().getNoteLabelsForLabel(labelId)) {
            if (!link.isRemoved) {
                addHistory(link.noteId, deviceId, HistoryEventType.LABEL_REMOVED, labelEventPayload(labelId), at)
            }
        }
        db.labelDao().deleteNoteLabelsForLabel(labelId)
        db.labelDao().deleteLabel(labelId)
        queue(EntityType.LABEL, labelId, ChangeOp.DELETE, labelKeyPayload(labelId), at, label.userId)
        true
    }

    /**
     * Put the label on the note. A removed join is reused, so a later remove can win. One history entry and
     * one note_label outbox row whose entity id is the note. The note's version is not touched.
     */
    suspend fun addLabelToNote(noteId: String, labelId: String, deviceId: String): Boolean = db.withTransaction {
        val note = notes.getNote(noteId) ?: return@withTransaction false
        db.labelDao().getLabel(labelId) ?: return@withTransaction false
        val existing = db.labelDao().getNoteLabel(noteId, labelId)
        if (existing != null && !existing.isRemoved) return@withTransaction false
        val at = now()
        val link = NoteLabelEntity(noteId = noteId, labelId = labelId, isRemoved = false, updatedAt = at)
        db.labelDao().upsertNoteLabel(link)
        addHistory(noteId, deviceId, HistoryEventType.LABEL_ADDED, labelEventPayload(labelId), at)
        queue(
            EntityType.NOTE_LABEL, noteId, if (existing == null) ChangeOp.CREATE else ChangeOp.UPDATE,
            noteLabelPayload(link), at, note.userId,
        )
        true
    }

    /** Take the label off the note. The join stays with is_removed set. One history entry and one outbox row. */
    suspend fun removeLabelFromNote(noteId: String, labelId: String, deviceId: String): Boolean = db.withTransaction {
        val note = notes.getNote(noteId) ?: return@withTransaction false
        val existing = db.labelDao().getNoteLabel(noteId, labelId)
        if (existing == null || existing.isRemoved) return@withTransaction false
        val at = now()
        val link = existing.copy(isRemoved = true, updatedAt = at)
        db.labelDao().upsertNoteLabel(link)
        addHistory(noteId, deviceId, HistoryEventType.LABEL_REMOVED, labelEventPayload(labelId), at)
        queue(EntityType.NOTE_LABEL, noteId, ChangeOp.UPDATE, noteLabelPayload(link), at, note.userId)
        true
    }

    // ---- Checklist ticks ----

    /**
     * Tick or untick one item. The tick lives on the note, so no version is cut. One tick row, one history
     * entry and one tick outbox row whose entity id is the note. Already in that state, or a missing note,
     * is left alone.
     */
    suspend fun setChecklistTick(noteId: String, itemId: String, ticked: Boolean, deviceId: String): Boolean =
        db.withTransaction {
            val note = notes.getNote(noteId) ?: return@withTransaction false
            val existing = notes.getTick(noteId, itemId)
            if (if (existing != null) existing.ticked == ticked else !ticked) return@withTransaction false
            val at = now()
            val tick = ChecklistTickEntity(noteId = noteId, itemId = itemId, ticked = ticked, updatedAt = at)
            notes.upsertTick(tick)
            addHistory(
                noteId, deviceId, if (ticked) HistoryEventType.TICKED else HistoryEventType.UNTICKED,
                tickEventPayload(itemId), at,
            )
            queue(
                EntityType.TICK, noteId, if (existing == null) ChangeOp.CREATE else ChangeOp.UPDATE,
                tickPayload(tick), at, note.userId,
            )
            true
        }

    // ---- Reminders ----

    /** Emits once at start and after any write to reminders or notes, since trashing a note pauses its reminder. */
    fun reminderChanges(): Flow<Unit> = db.invalidationTracker.createFlow("reminders", "notes").map { }

    suspend fun getReminder(noteId: String): ReminderEntity? = db.reminderDao().get(noteId)

    /**
     * Set the note's one reminder, or move it. A past time is refused before any write; the same time is left
     * as it is. A change writes the reminder, one history entry and one outbox row. No version is cut.
     * `repeat_interval` stays empty: repeating reminders are version 2.
     */
    suspend fun setReminder(noteId: String, fireAt: Instant, deviceId: String): SetReminderResult {
        val at = now()
        val due = fireAt.truncatedTo(ChronoUnit.MILLIS)
        if (refusalForFireAt(due, at) != null) return SetReminderResult.PastTime
        return db.withTransaction {
            val note = notes.getNote(noteId) ?: return@withTransaction SetReminderResult.NoNote
            val existing = db.reminderDao().get(noteId)
            if (existing != null && existing.fireAt == due) return@withTransaction SetReminderResult.Saved(changed = false)
            val reminder = ReminderEntity(
                noteId = noteId, userId = note.userId, fireAt = due, repeatInterval = null,
                lastFiredAt = null, dismissedAt = null, pushSentAt = null, updatedAt = at,
            )
            db.reminderDao().upsert(reminder)
            addHistory(
                noteId, deviceId,
                if (existing == null) HistoryEventType.REMINDER_SET else HistoryEventType.REMINDER_CHANGED,
                reminderEventPayload(due), at,
            )
            queue(
                EntityType.REMINDER, noteId, if (existing == null) ChangeOp.CREATE else ChangeOp.UPDATE,
                reminderPayload(reminder), at, note.userId,
            )
            SetReminderResult.Saved(changed = true)
        }
    }

    /** Remove the note's reminder: one history entry and one outbox row. A note with none is left alone. */
    suspend fun removeReminder(noteId: String, deviceId: String): Boolean = db.withTransaction {
        val note = notes.getNote(noteId) ?: return@withTransaction false
        val existing = db.reminderDao().get(noteId) ?: return@withTransaction false
        val at = now()
        db.reminderDao().delete(noteId)
        addHistory(noteId, deviceId, HistoryEventType.REMINDER_REMOVED, reminderEventPayload(existing.fireAt), at)
        queue(EntityType.REMINDER, noteId, ChangeOp.DELETE, reminderKeyPayload(noteId), at, note.userId)
        true
    }

    /** Every reminder, soonest first, with its pause state and the note's current title. */
    suspend fun listReminderWatches(): List<ReminderWatch> =
        db.reminderDao().getAll().sortedWith(compareBy<ReminderEntity> { it.fireAt }.thenBy { it.noteId }).map { reminder ->
            val note = notes.getNote(reminder.noteId)
            ReminderWatch(
                noteId = reminder.noteId,
                fireAt = reminder.fireAt,
                lastFiredAt = reminder.lastFiredAt,
                paused = reminderIsPaused(note != null, note?.trashedAt),
                title = note?.currentVersionId?.let { notes.getVersion(it) }?.title,
            )
        }

    /**
     * Record that this fire time was delivered, so it is not shown again here or on the next boot. Only one
     * caller wins, so an alarm and a late check can never both show it. No history entry: firing is not a set,
     * change or remove. One outbox row, because the reminder row changed. A different fire time, or one already
     * delivered, is left alone. An alarm that runs early is recorded at the fire time, so it still counts.
     */
    suspend fun markReminderFired(noteId: String, fireAt: Instant): Boolean = db.withTransaction {
        val existing = db.reminderDao().get(noteId) ?: return@withTransaction false
        if (existing.fireAt != fireAt || reminderHasFired(existing.fireAt, existing.lastFiredAt)) {
            return@withTransaction false
        }
        val at = now()
        val reminder = existing.copy(lastFiredAt = if (at >= fireAt) at else fireAt, updatedAt = at)
        db.reminderDao().upsert(reminder)
        queue(EntityType.REMINDER, noteId, ChangeOp.UPDATE, reminderPayload(reminder), at, reminder.userId)
        true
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
        addHistory(noteId, deviceId, type, payload = null, at = at)
        queue(EntityType.NOTE, noteId, ChangeOp.UPDATE, notePayload(note), at, note.userId)
        true
    }

    private suspend fun addHistory(noteId: String, deviceId: String, type: HistoryEventType, payload: JsonObject?, at: Instant) {
        db.historyDao().upsert(
            HistoryEventEntity(id = newId(), noteId = noteId, deviceId = deviceId, type = type, payload = payload, occurredAt = at),
        )
    }

    /** Active labels on each note, by name, for the card chips. */
    /** A checklist card's ticked item ids; a text note has none. */
    private suspend fun cardTicks(noteId: String, version: NoteVersionEntity): Set<String> =
        if (version.kind == NoteKind.CHECKLIST) listTickedItemIds(noteId) else emptySet()

    private suspend fun chipsByNote(): Map<String, List<CardLabel>> {
        val labels = db.labelDao().getAllLabels().associate { it.id to it.name }
        return db.labelDao().getAllNoteLabels()
            .filter { !it.isRemoved }
            .mapNotNull { link -> labels[link.labelId]?.let { link.noteId to CardLabel(link.labelId, it) } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.sortedWith(compareBy<CardLabel> { it.name.lowercase() }.thenBy { it.id }) }
    }

    private suspend fun labelNameTaken(userId: String?, name: String, exceptId: String?): Boolean {
        val key = name.lowercase()
        return db.labelDao().getAllLabels().any { it.id != exceptId && it.userId == userId && it.name.lowercase() == key }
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
        // Sync waits a moment after this, so it reads the row once the transaction has committed.
        queuedChanges.tryEmit(Unit)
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

/** A trimmed label name, or null when blank. */
private fun cleanLabelName(name: String): String? = name.trim().ifEmpty { null }

/** `%word%` for `LIKE … ESCAPE '\'`, with `\`, `%` and `_` in the word matched as themselves. */
internal fun likeContains(word: String): String =
    "%" + word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** The word as it is written inside a JSON string, so LIKE can find it in the stored checklist items. */
internal fun jsonStringContent(word: String): String = JsonPrimitive(word).toString().let { it.substring(1, it.length - 1) }

private fun JsonObject.noteId(): String? = get("note_id")?.jsonPrimitive?.contentOrNull

private fun JsonObject.deviceId(): String? = get("device_id")?.jsonPrimitive?.contentOrNull
