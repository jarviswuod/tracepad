package com.tracepad.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import java.time.Instant

// Reads and writes for each device table. Screens and sync reach the database only
// through these DAOs. Rows are written with upsert because pulled rows may repeat.

@Dao
interface NoteDao {
    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNote(id: String): NoteEntity?

    @Query("SELECT * FROM notes")
    suspend fun getAllNotes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE trashed_at IS NOT NULL")
    suspend fun getTrashedNotes(): List<NoteEntity>

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: String)

    /** Versions are never changed, so a repeated insert is ignored rather than replaced. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVersion(version: NoteVersionEntity)

    @Query("SELECT * FROM note_versions WHERE id = :id")
    suspend fun getVersion(id: String): NoteVersionEntity?

    /** The server's receive time, once it has accepted the version. The text is never changed. */
    @Query("UPDATE note_versions SET received_at = :receivedAt WHERE id = :id AND received_at IS NULL")
    suspend fun setVersionReceivedAt(id: String, receivedAt: Instant)

    @Query("SELECT * FROM note_versions WHERE note_id = :noteId ORDER BY created_at DESC")
    suspend fun getVersions(noteId: String): List<NoteVersionEntity>

    @Query("DELETE FROM note_versions WHERE note_id = :noteId")
    suspend fun deleteVersions(noteId: String)

    @Upsert
    suspend fun upsertDraft(draft: DraftEntity)

    @Query("SELECT * FROM drafts WHERE note_id = :noteId AND device_id = :deviceId")
    suspend fun getDraft(noteId: String, deviceId: String): DraftEntity?

    @Query("SELECT * FROM drafts WHERE device_id = :deviceId")
    suspend fun getDraftsForDevice(deviceId: String): List<DraftEntity>

    @Query("DELETE FROM drafts WHERE note_id = :noteId AND device_id = :deviceId")
    suspend fun deleteDraft(noteId: String, deviceId: String): Int

    @Query("DELETE FROM drafts WHERE note_id = :noteId")
    suspend fun deleteDrafts(noteId: String)

    @Query("SELECT * FROM drafts WHERE note_id = :noteId")
    suspend fun getDraftsForNote(noteId: String): List<DraftEntity>

    @Upsert
    suspend fun upsertTick(tick: ChecklistTickEntity)

    @Query("SELECT * FROM checklist_ticks WHERE note_id = :noteId")
    suspend fun getTicks(noteId: String): List<ChecklistTickEntity>

    @Query("DELETE FROM checklist_ticks WHERE note_id = :noteId")
    suspend fun deleteTicks(noteId: String)

    @Query("SELECT * FROM checklist_ticks WHERE note_id = :noteId AND item_id = :itemId")
    suspend fun getTick(noteId: String, itemId: String): ChecklistTickEntity?

    /**
     * Search, as SQL `LIKE '%word%'` over each note's current title, body and checklist items.
     * SQLite's LIKE ignores case. Old versions are never read: the join is on the current version only.
     * Trashed notes never match. Archived notes match only when [includeArchived] is set.
     * A [labelId] keeps the search inside that label.
     * [itemsPattern] runs on the items' stored JSON, so a hit there may be a key or an id; the caller
     * checks the item text before it shows the note.
     */
    @Query(
        """
        SELECT n.id FROM notes n
        JOIN note_versions v ON v.id = n.current_version_id
        WHERE n.trashed_at IS NULL
          AND (:includeArchived OR n.is_archived = 0)
          AND (:labelId IS NULL OR n.id IN (
                SELECT note_id FROM note_labels WHERE label_id = :labelId AND is_removed = 0))
          AND (v.title LIKE :pattern ESCAPE '\'
               OR v.body LIKE :pattern ESCAPE '\'
               OR v.checklist_items LIKE :itemsPattern ESCAPE '\')
        """,
    )
    suspend fun searchNoteIds(pattern: String, itemsPattern: String, includeArchived: Boolean, labelId: String?): List<String>
}

@Dao
interface ConflictDao {
    @Upsert
    suspend fun upsert(conflict: ConflictEntity)

    @Query("SELECT * FROM conflicts WHERE id = :id")
    suspend fun get(id: String): ConflictEntity?

    @Query("DELETE FROM conflicts WHERE note_id = :noteId")
    suspend fun deleteForNote(noteId: String)

    @Query("SELECT * FROM conflicts WHERE note_id = :noteId")
    suspend fun getForNote(noteId: String): List<ConflictEntity>

    @Query("SELECT * FROM conflicts WHERE resolved_at IS NULL")
    suspend fun getOpen(): List<ConflictEntity>
}

@Dao
interface HistoryDao {
    @Upsert
    suspend fun upsert(event: HistoryEventEntity)

    @Query("SELECT * FROM history_events WHERE note_id = :noteId ORDER BY occurred_at DESC")
    suspend fun getForNote(noteId: String): List<HistoryEventEntity>

    @Query("DELETE FROM history_events WHERE note_id = :noteId")
    suspend fun deleteForNote(noteId: String)
}

@Dao
interface LabelDao {
    @Upsert
    suspend fun upsertLabel(label: LabelEntity)

    @Query("SELECT * FROM labels WHERE id = :id")
    suspend fun getLabel(id: String): LabelEntity?

    @Query("SELECT * FROM labels")
    suspend fun getAllLabels(): List<LabelEntity>

    @Query("SELECT * FROM note_labels")
    suspend fun getAllNoteLabels(): List<NoteLabelEntity>

    @Query("DELETE FROM note_labels WHERE note_id = :noteId")
    suspend fun deleteNoteLabels(noteId: String)

    @Upsert
    suspend fun upsertNoteLabel(noteLabel: NoteLabelEntity)

    @Query("SELECT * FROM note_labels WHERE note_id = :noteId AND label_id = :labelId")
    suspend fun getNoteLabel(noteId: String, labelId: String): NoteLabelEntity?

    @Query("SELECT * FROM note_labels WHERE note_id = :noteId")
    suspend fun getNoteLabelsForNote(noteId: String): List<NoteLabelEntity>

    @Query("SELECT * FROM note_labels WHERE label_id = :labelId")
    suspend fun getNoteLabelsForLabel(labelId: String): List<NoteLabelEntity>

    @Query("DELETE FROM note_labels WHERE label_id = :labelId")
    suspend fun deleteNoteLabelsForLabel(labelId: String)

    @Query("DELETE FROM labels WHERE id = :id")
    suspend fun deleteLabel(id: String)
}

@Dao
interface ReminderDao {
    @Upsert
    suspend fun upsert(reminder: ReminderEntity)

    @Query("SELECT * FROM reminders WHERE note_id = :noteId")
    suspend fun get(noteId: String): ReminderEntity?

    @Query("SELECT * FROM reminders")
    suspend fun getAll(): List<ReminderEntity>

    @Query("DELETE FROM reminders WHERE note_id = :noteId")
    suspend fun delete(noteId: String)
}

@Dao
interface OutboxDao {
    @Insert
    suspend fun insert(row: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE status = 'pending' ORDER BY created_at LIMIT :limit")
    suspend fun getPending(limit: Int): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE status = 'pending' ORDER BY created_at")
    suspend fun getAllPending(): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE outbox SET status = 'sent' WHERE id IN (:ids)")
    suspend fun markSent(ids: List<String>)

    @Query("SELECT COUNT(*) FROM outbox WHERE status = 'pending'")
    suspend fun countPending(): Int

    @Query("SELECT * FROM outbox WHERE id = :id")
    suspend fun get(id: String): OutboxEntity?

    @Update
    suspend fun update(row: OutboxEntity)
}

@Dao
interface DeviceDao {
    @Upsert
    suspend fun upsert(device: DeviceEntity)

    @Query("SELECT * FROM devices WHERE id = :id")
    suspend fun get(id: String): DeviceEntity?

    @Query("SELECT * FROM devices")
    suspend fun getAll(): List<DeviceEntity>
}

/** Writes that sync and sign-in make across many tables at once. */
@Dao
interface SyncDao {
    // ---- First sign-in: guest rows join the account. A row that already has a user is left alone. ----

    @Query("UPDATE notes SET user_id = :userId WHERE user_id IS NULL")
    suspend fun claimNotes(userId: String)

    @Query("UPDATE labels SET user_id = :userId WHERE user_id IS NULL")
    suspend fun claimLabels(userId: String)

    @Query("UPDATE reminders SET user_id = :userId WHERE user_id IS NULL")
    suspend fun claimReminders(userId: String)

    /** Sent rows are history and keep what they had. */
    @Query("UPDATE outbox SET user_id = :userId WHERE user_id IS NULL AND status = 'pending'")
    suspend fun claimPendingOutbox(userId: String)

    // ---- Log out: every row leaves this device. ----

    @Query("DELETE FROM notes")
    suspend fun deleteNotes()

    @Query("DELETE FROM note_versions")
    suspend fun deleteVersions()

    @Query("DELETE FROM checklist_ticks")
    suspend fun deleteTicks()

    @Query("DELETE FROM drafts")
    suspend fun deleteDrafts()

    @Query("DELETE FROM conflicts")
    suspend fun deleteConflicts()

    @Query("DELETE FROM history_events")
    suspend fun deleteHistory()

    @Query("DELETE FROM labels")
    suspend fun deleteLabels()

    @Query("DELETE FROM note_labels")
    suspend fun deleteNoteLabels()

    @Query("DELETE FROM reminders")
    suspend fun deleteReminders()

    @Query("DELETE FROM outbox")
    suspend fun deleteOutbox()

    @Query("DELETE FROM devices")
    suspend fun deleteDevices()

    @Query("DELETE FROM local_sync_state")
    suspend fun deleteSyncState()
}

@Dao
interface LocalSyncStateDao {
    @Upsert
    suspend fun upsert(state: LocalSyncStateEntity)

    @Query("SELECT * FROM local_sync_state WHERE device_id = :deviceId")
    suspend fun get(deviceId: String): LocalSyncStateEntity?

    /** This device's row. There is only one. */
    @Query("SELECT * FROM local_sync_state LIMIT 1")
    suspend fun getFirst(): LocalSyncStateEntity?
}
