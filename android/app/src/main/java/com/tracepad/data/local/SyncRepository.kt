package com.tracepad.data.local

import androidx.room.withTransaction
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.OutboxStatus
import com.tracepad.domain.VersionLink
import com.tracepad.domain.arrive
import com.tracepad.domain.Arrival
import com.tracepad.domain.parentsOf
import com.tracepad.domain.pointerAfterConflict
import com.tracepad.domain.pointerAfterNoteRow
import com.tracepad.domain.Conflict
import java.time.Instant

// The device side of sync and sign-in: the same rules as web/src/data/sync.ts and session.ts.
// Pulled rows are applied in one Room transaction. The bookmark is saved separately, after that commits.

/** What [SyncRepository.applyPulled] did. */
data class ApplyResult(
    /** The bookmark that is safe to save. It stops before the first row held back for the open note. */
    val bookmark: Long,
    /** True when a row was held back. The next pull offers it again. */
    val deferred: Boolean,
)

class SyncRepository(
    private val db: TracepadDatabase,
    /** This device's id, made on first use. */
    private val deviceId: suspend () -> String,
) {
    private val notes get() = db.noteDao()
    private val outbox get() = db.outboxDao()
    private val sync get() = db.syncDao()

    suspend fun localState(): LocalSyncStateEntity {
        val id = deviceId()
        return db.localSyncStateDao().get(id) ?: LocalSyncStateEntity(id, userId = null, bookmark = 0, lastSyncAt = null)
    }

    /** The account this device is signed in to, or null for a guest. */
    suspend fun signedInUserId(): String? = localState().userId

    /** Written only after the pulled rows have committed. */
    suspend fun saveBookmark(bookmark: Long, lastSyncAt: Instant) {
        db.localSyncStateDao().upsert(localState().copy(bookmark = bookmark, lastSyncAt = lastSyncAt))
    }

    /**
     * First sign-in on this device: the guest's rows join the account. Notes, labels, reminders and
     * pending outbox rows with no user get this one, and the device remembers the user. One transaction,
     * so a crash leaves either a guest or a member, never half of each. Nothing is replaced. Sent outbox
     * rows are history. Sync starts afterwards: push, then pull.
     */
    suspend fun joinAccount(userId: String) {
        val state = localState()
        db.withTransaction {
            sync.claimNotes(userId)
            sync.claimLabels(userId)
            sync.claimReminders(userId)
            sync.claimPendingOutbox(userId)
            db.localSyncStateDao().upsert(state.copy(userId = userId))
        }
    }

    /**
     * Log out: every note, version, draft, label, reminder and outbox row leaves this device.
     * The device id stays, with no user and the bookmark back at 0. One transaction.
     */
    suspend fun clearLocalData() {
        val id = deviceId()
        db.withTransaction {
            sync.deleteNotes()
            sync.deleteVersions()
            sync.deleteTicks()
            sync.deleteDrafts()
            sync.deleteConflicts()
            sync.deleteHistory()
            sync.deleteLabels()
            sync.deleteNoteLabels()
            sync.deleteReminders()
            sync.deleteOutbox()
            sync.deleteDevices()
            sync.deleteSyncState()
            db.localSyncStateDao().upsert(LocalSyncStateEntity(id, userId = null, bookmark = 0, lastSyncAt = null))
        }
    }

    /**
     * Pending rows, oldest first. A draft waits until its note exists on this device: a brand-new note has
     * no note row until its first version, and the server needs the note for the draft.
     */
    suspend fun listPushableOutbox(): List<OutboxEntity> {
        val known = HashMap<String, Boolean>()
        return outbox.getAllPending().filter { row ->
            row.entityType != EntityType.DRAFT || known.getOrPut(row.entityId) { notes.getNote(row.entityId) != null }
        }
    }

    /** What the sync icon counts as waiting. */
    suspend fun countWaiting(): Int = listPushableOutbox().size

    /** Every change not accepted yet, for the log-out warning. */
    suspend fun countPending(): Int = outbox.countPending()

    /** Accepted rows are marked sent. Rows not listed stay pending, so a partial push retries them. */
    suspend fun markSent(ids: List<String>) {
        if (ids.isEmpty()) return
        db.withTransaction { ids.chunked(500).forEach { outbox.markSent(it) } }
    }

    /** Rows the server refused stay pending. Each keeps the reason and one more attempt. */
    suspend fun recordRejections(rejected: List<Pair<String, String>>) {
        if (rejected.isEmpty()) return
        db.withTransaction {
            for ((id, message) in rejected) {
                val row = outbox.get(id) ?: continue
                if (row.status != OutboxStatus.PENDING) continue
                outbox.update(row.copy(attempts = row.attempts + 1, lastError = message))
            }
        }
    }

    /**
     * Apply pulled rows in one transaction. A row is applied when this device has nothing for it or the row
     * is not older than what is stored, whatever its seq. A newer local change is left alone. Note rows follow
     * server receive order instead, and text follows parent links and the server's conflict rows.
     * Rows for [openNoteId] are not applied: the note being typed in is never touched. Drafts from other
     * devices are the exception, since they never touch this device's text: the open note shows them
     * read-only ("Laptop is editing"). This device's own drafts are never replaced by a pull.
     */
    suspend fun applyPulled(
        changes: List<PulledChange>,
        since: Long,
        bookmark: Long,
        userId: String?,
        openNoteId: String?,
    ): ApplyResult {
        val ownDeviceId = deviceId()
        var firstHeldBack: Long? = null
        db.withTransaction {
            val named = HashSet<String>()
            for (change in changes) {
                // Every row says which device pushed it, so that device's name is known for drafts and banners.
                val from = change.deviceId
                if (from != null && from != ownDeviceId && change.deviceName != null && named.add(from)) {
                    db.deviceDao().upsert(DeviceEntity(from, change.deviceName))
                }
                if (change.entityType == EntityType.DRAFT) {
                    applyDraft(change, ownDeviceId)
                    continue
                }
                if (openNoteId != null && change.noteId == openNoteId) {
                    if (firstHeldBack == null) firstHeldBack = change.seq
                    continue
                }
                applyOne(change, userId)
            }
        }
        val held = firstHeldBack ?: return ApplyResult(bookmark, deferred = false)
        return ApplyResult(maxOf(since, held - 1), deferred = true)
    }

    private suspend fun applyOne(change: PulledChange, userId: String?) {
        if (change.isRemoval) {
            when {
                change.op == ChangeOp.PURGE && change.entityType == EntityType.NOTE -> removeNote(change.entityId)
                change.op == ChangeOp.DELETE && change.entityType == EntityType.LABEL -> {
                    db.labelDao().deleteNoteLabelsForLabel(change.entityId)
                    db.labelDao().deleteLabel(change.entityId)
                }
                change.op == ChangeOp.DELETE && change.entityType == EntityType.REMINDER ->
                    db.reminderDao().delete(change.entityId)
            }
            return
        }
        val payload = change.payload
        when (change.entityType) {
            EntityType.NOTE -> {
                val record = pulledNote(payload) ?: return
                val local = notes.getNote(record.id)
                // Later wins by server receive time, never the device clock. A row older than the one this device
                // holds is skipped, even after the bookmark. A change this device hasn't sent yet will reach the
                // server after this row, so it is kept.
                if (local != null &&
                    ((local.serverUpdatedAt != null && change.receivedAt < local.serverUpdatedAt) ||
                        hasPendingNoteRow(local.id))
                ) {
                    return
                }
                // The text pointer only moves forward. A row built on an older version keeps the newer text.
                val current = if (local != null) {
                    pointerAfterNoteRow(record.currentVersionId, local.currentVersionId, noteParents(local.id))
                } else {
                    record.currentVersionId
                }
                notes.upsertNote(
                    record.copy(
                        currentVersionId = current,
                        updatedAt = if (local != null) later(local.updatedAt, record.updatedAt) else record.updatedAt,
                        userId = local?.userId ?: userId,
                        sortPosition = local?.sortPosition,
                        serverUpdatedAt = change.receivedAt,
                    ),
                )
            }
            EntityType.VERSION -> {
                val record = pulledVersion(payload, change.receivedAt) ?: return
                val local = notes.getVersion(record.id)
                // A version never changes. Only its receive time can be new.
                if (local != null) {
                    if (local.receivedAt == null) notes.setVersionReceivedAt(local.id, change.receivedAt)
                    return
                }
                notes.insertVersion(record)
                followVersion(record)
            }
            EntityType.TICK -> {
                val record = pulledTick(payload) ?: return
                val local = notes.getTick(record.noteId, record.itemId)
                if (local != null && record.updatedAt < local.updatedAt) return
                notes.upsertTick(record)
            }
            EntityType.CONFLICT -> {
                val record = pulledConflict(payload) ?: return
                val local = db.conflictDao().get(record.id)
                // A resolved conflict is not reopened by an older, unresolved copy.
                if (local?.resolvedAt != null && record.resolvedAt == null) return
                db.conflictDao().upsert(record)
                followConflict(record)
            }
            EntityType.HISTORY -> {
                val record = pulledHistory(payload) ?: return
                if (db.historyDao().getForNote(record.noteId).any { it.id == record.id }) return
                db.historyDao().upsert(record)
            }
            EntityType.LABEL -> {
                val record = pulledLabel(payload) ?: return
                val local = db.labelDao().getLabel(record.id)
                if (local != null && record.updatedAt < local.updatedAt) return
                db.labelDao().upsertLabel(record.copy(userId = local?.userId ?: userId))
            }
            EntityType.NOTE_LABEL -> {
                val record = pulledNoteLabel(payload) ?: return
                val local = db.labelDao().getNoteLabel(record.noteId, record.labelId)
                if (local != null && record.updatedAt < local.updatedAt) return
                db.labelDao().upsertNoteLabel(record)
            }
            EntityType.REMINDER -> {
                val record = pulledReminder(payload) ?: return
                val local = db.reminderDao().get(record.noteId)
                if (local != null && record.updatedAt < local.updatedAt) return
                db.reminderDao().upsert(record.copy(userId = local?.userId ?: userId, pushSentAt = local?.pushSentAt))
            }
            EntityType.DRAFT -> Unit // Applied by applyDraft.
        }
    }

    /**
     * Another device's draft: kept per note and device, so it never replaces this device's draft.
     * A delete means that draft became a version there (or was discarded), so it goes here too.
     */
    private suspend fun applyDraft(change: PulledChange, ownDeviceId: String) {
        if (change.isRemoval) {
            val from = change.deviceId
            if (change.op != ChangeOp.DELETE || from == null || from == ownDeviceId) return
            notes.deleteDraft(change.entityId, from)
            return
        }
        val draft = pulledDraft(change.payload) ?: return
        if (draft.deviceId == ownDeviceId) return
        val local = notes.getDraft(draft.noteId, draft.deviceId)
        if (local != null && draft.updatedAt < local.updatedAt) return
        notes.upsertDraft(draft)
    }

    private suspend fun hasPendingNoteRow(noteId: String): Boolean =
        outbox.getAllPending().any { it.entityType == EntityType.NOTE && it.entityId == noteId }

    private suspend fun noteParents(noteId: String) =
        parentsOf(notes.getVersions(noteId).map { VersionLink(it.id, it.parentVersionId) })

    /**
     * An edit from another device. Built on the version shown here, it becomes current. Built on a version
     * that is no longer current, it waits: the server's conflict row follows it.
     * A trashed or archived note stays where it is.
     */
    private suspend fun followVersion(version: NoteVersionEntity) {
        val note = notes.getNote(version.noteId) ?: return
        val open = db.conflictDao().getForNote(version.noteId)
        val arrival = arrive(
            versionId = version.id,
            parentVersionId = version.parentVersionId,
            currentVersionId = note.currentVersionId,
            openConflictOnParent = open.any { it.resolvedAt == null && it.conflictingVersionId == version.parentVersionId },
            parentOf = noteParents(version.noteId),
        )
        if (arrival != Arrival.FAST_FORWARD) return
        notes.upsertNote(note.copy(currentVersionId = version.id, updatedAt = later(note.updatedAt, version.createdAt)))
    }

    /** An open conflict shows the merged edit. A pick shows the chosen one. Nothing is deleted. */
    private suspend fun followConflict(conflict: ConflictEntity) {
        val note = notes.getNote(conflict.noteId) ?: return
        val target = pointerAfterConflict(conflict.toDomain(), note.currentVersionId, noteParents(conflict.noteId))
        // A version this device doesn't hold yet would leave the card empty. The pointer waits for it.
        if (target == note.currentVersionId || notes.getVersion(target) == null) return
        notes.upsertNote(note.copy(currentVersionId = target))
    }

    /** The note and everything that hangs off it, as a purge on another device removes it. Nothing is queued. */
    private suspend fun removeNote(noteId: String) {
        notes.deleteVersions(noteId)
        notes.deleteTicks(noteId)
        notes.deleteDrafts(noteId)
        db.conflictDao().deleteForNote(noteId)
        db.historyDao().deleteForNote(noteId)
        db.labelDao().deleteNoteLabels(noteId)
        db.reminderDao().delete(noteId)
        notes.deleteNote(noteId)
    }
}

private fun later(a: Instant, b: Instant): Instant = if (b > a) b else a

internal fun ConflictEntity.toDomain(): Conflict =
    Conflict(id, noteId, mergedVersionId, conflictingVersionId, detectedAt, resolvedAt, chosenVersionId)
