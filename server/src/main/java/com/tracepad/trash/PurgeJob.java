package com.tracepad.trash;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.tracepad.notes.Note;
import com.tracepad.notes.NoteRepository;
import com.tracepad.sync.ChangeLog;
import com.tracepad.sync.ChangeLogRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * The daily job. Notes trashed more than 30 days ago are deleted forever
 * through {@link Purger}, each with a {@code purge} change_log row so devices
 * remove them on their next pull. Tombstones older than 60 days are removed.
 *
 * The change_log row needs a device, and the server has none, so the row is
 * recorded under the device whose row last changed the note (normally the one
 * that trashed it).
 */
@Slf4j
@Component
public class PurgeJob {
    static final Duration TRASH_KEPT = Duration.ofDays(30);
    static final Duration TOMBSTONES_KEPT = Duration.ofDays(60);

    private final NoteRepository notes;
    private final TombstoneRepository tombstones;
    private final ChangeLogRepository changeLog;
    private final Purger purger;
    private final Clock clock;
    private final TransactionTemplate tx;

    PurgeJob(NoteRepository notes, TombstoneRepository tombstones, ChangeLogRepository changeLog, Purger purger,
            Clock clock, PlatformTransactionManager transactions) {
        this.notes = notes;
        this.tombstones = tombstones;
        this.changeLog = changeLog;
        this.purger = purger;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    @Scheduled(cron = "${tracepad.purge.cron:0 0 3 * * *}", zone = "UTC")
    public void run() {
        purgeExpiredTrash();
        removeOldTombstones();
    }

    /**
     * Deletes forever every note trashed before now minus 30 days. Returns how
     * many.
     */
    public int purgeExpiredTrash() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime cutoff = now.minus(TRASH_KEPT);
        int purged = 0;
        // One transaction per note, so one bad note doesn't hold back the rest.
        for (UUID id : notes.findIdsTrashedBefore(cutoff)) {
            try {
                if (Boolean.TRUE.equals(tx.execute(status -> purgeOne(id, now, cutoff)))) {
                    purged++;
                }
            } catch (RuntimeException e) {
                log.warn("purge failed for a note: {}", e.getClass().getName());
            }
        }
        if (purged > 0) {
            log.info("purge job removed trashed notes");
        }
        return purged;
    }

    private boolean purgeOne(UUID id, OffsetDateTime now, OffsetDateTime cutoff) {
        // Checked again under the lock: a push may have restored the note since the
        // list was read.
        Optional<Note> locked = notes.findLockedById(id);
        if (locked.isEmpty() || locked.get().getTrashedAt() == null || !locked.get().getTrashedAt().isBefore(cutoff)) {
            return false;
        }
        UUID userId = locked.get().getUserId();
        Optional<UUID> device = changeLog.findFirstByUserIdAndEntityTypeAndEntityIdOrderBySeqDesc(userId, "note", id)
                .map(ChangeLog::getDeviceId);
        if (device.isEmpty()) {
            log.warn("purge skipped a note with no logged device");
            return false;
        }
        ChangeLog entry = changeLog.saveAndFlush(new ChangeLog(UUID.randomUUID(), userId, device.get(), "note", id,
                "purge", JsonNodeFactory.instance.objectNode(), now, now));
        purger.purge(userId, id, entry.getSeq(), now);
        return true;
    }

    /** Removes tombstones written before now minus 60 days. Returns how many. */
    public int removeOldTombstones() {
        OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(TOMBSTONES_KEPT);
        Integer removed = tx.execute(status -> tombstones.deleteOlderThan(cutoff));
        if (removed != null && removed > 0) {
            log.info("purge job removed old tombstones");
        }
        return removed == null ? 0 : removed;
    }
}
