package com.tracepad.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

// Reads and writes for each device table. Screens and sync reach the database only
// through these DAOs. Rows are written with upsert because pulled rows may repeat.

@Dao
interface NoteDao {
    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getNote(id: String): NoteEntity?

    /** Versions are never changed, so a repeated insert is ignored rather than replaced. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVersion(version: NoteVersionEntity)

    @Query("SELECT * FROM note_versions WHERE id = :id")
    suspend fun getVersion(id: String): NoteVersionEntity?

    @Query("SELECT * FROM note_versions WHERE note_id = :noteId ORDER BY created_at DESC")
    suspend fun getVersions(noteId: String): List<NoteVersionEntity>

    @Upsert
    suspend fun upsertDraft(draft: DraftEntity)

    @Query("SELECT * FROM drafts WHERE note_id = :noteId AND device_id = :deviceId")
    suspend fun getDraft(noteId: String, deviceId: String): DraftEntity?

    @Upsert
    suspend fun upsertTick(tick: ChecklistTickEntity)

    @Query("SELECT * FROM checklist_ticks WHERE note_id = :noteId")
    suspend fun getTicks(noteId: String): List<ChecklistTickEntity>
}

@Dao
interface ConflictDao {
    @Upsert
    suspend fun upsert(conflict: ConflictEntity)

    @Query("SELECT * FROM conflicts WHERE id = :id")
    suspend fun get(id: String): ConflictEntity?
}

@Dao
interface HistoryDao {
    @Upsert
    suspend fun upsert(event: HistoryEventEntity)

    @Query("SELECT * FROM history_events WHERE note_id = :noteId ORDER BY occurred_at DESC")
    suspend fun getForNote(noteId: String): List<HistoryEventEntity>
}

@Dao
interface LabelDao {
    @Upsert
    suspend fun upsertLabel(label: LabelEntity)

    @Query("SELECT * FROM labels WHERE id = :id")
    suspend fun getLabel(id: String): LabelEntity?

    @Upsert
    suspend fun upsertNoteLabel(noteLabel: NoteLabelEntity)

    @Query("SELECT * FROM note_labels WHERE note_id = :noteId AND label_id = :labelId")
    suspend fun getNoteLabel(noteId: String, labelId: String): NoteLabelEntity?
}

@Dao
interface ReminderDao {
    @Upsert
    suspend fun upsert(reminder: ReminderEntity)

    @Query("SELECT * FROM reminders WHERE note_id = :noteId")
    suspend fun get(noteId: String): ReminderEntity?
}

@Dao
interface OutboxDao {
    @Insert
    suspend fun insert(row: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE status = 'pending' ORDER BY created_at LIMIT :limit")
    suspend fun getPending(limit: Int): List<OutboxEntity>

    @Query("UPDATE outbox SET status = 'sent' WHERE id IN (:ids)")
    suspend fun markSent(ids: List<String>)

    @Query("SELECT COUNT(*) FROM outbox WHERE status = 'pending'")
    suspend fun countPending(): Int
}

@Dao
interface LocalSyncStateDao {
    @Upsert
    suspend fun upsert(state: LocalSyncStateEntity)

    @Query("SELECT * FROM local_sync_state WHERE device_id = :deviceId")
    suspend fun get(deviceId: String): LocalSyncStateEntity?
}
