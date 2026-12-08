package com.tracepad.trash;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tracepad.notes.NoteRepository;

/**
 * Deletes a note forever. Both a device's "delete forever" (a pushed
 * {@code purge} row) and the daily 30-day job come through here.
 */
@Component
public class Purger {
    private final NoteRepository notes;
    private final TombstoneRepository tombstones;

    Purger(NoteRepository notes, TombstoneRepository tombstones) {
        this.notes = notes;
        this.tombstones = tombstones;
    }

    /**
     * Removes the note row (the database cascade takes its versions, drafts, ticks,
     * history, conflicts, label links and reminder) and writes its tombstone,
     * pointing at the {@code purge} change_log row with this {@code seq}. A note
     * that is gone already still gets its tombstone, for offline devices. Runs in
     * the caller's transaction, so the log row, the delete and the tombstone
     * commit together.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void purge(UUID userId, UUID noteId, long seq, OffsetDateTime now) {
        notes.deleteOwned(noteId, userId);
        if (!tombstones.existsById(noteId)) {
            tombstones.saveAndFlush(new Tombstone(noteId, userId, seq, now));
        }
    }
}
