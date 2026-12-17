package com.tracepad.reminders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface ReminderRepository extends JpaRepository<Reminder, UUID> {

  /**
   * Reminders the backup push still owes, oldest first: due by now, not
   * dismissed, not pushed yet, the note not in the trash, and the account not
   * deleted.
   */
  @Query("""
      select r.noteId from Reminder r, Note n, User u
      where n.id = r.noteId and u.id = r.userId
        and r.fireAt <= :now and r.dismissedAt is null and r.pushSentAt is null
        and n.trashedAt is null and u.deletedAt is null
      order by r.fireAt, r.noteId
      """)
  List<UUID> findDueForPush(@Param("now") OffsetDateTime now);

  /**
   * The same check as {@link #findDueForPush} for one reminder, run again once it
   * is locked.
   */
  @Query("""
      select count(r) > 0 from Reminder r, Note n, User u
      where r.noteId = :noteId and n.id = r.noteId and u.id = r.userId
        and r.fireAt <= :now and r.dismissedAt is null and r.pushSentAt is null
        and n.trashedAt is null and u.deletedAt is null
      """)
  boolean isDueForPush(@Param("noteId") UUID noteId, @Param("now") OffsetDateTime now);

  /**
   * The title of the note's current version, for the notification. Empty when it
   * has none.
   */
  @Query("select v.title from Note n, NoteVersion v where n.id = :noteId and v.id = n.currentVersionId")
  Optional<String> findNoteTitle(@Param("noteId") UUID noteId);

  /**
   * The reminder, locked until the transaction ends, so a push can't move it
   * while it is being sent.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from Reminder r where r.noteId = :noteId")
  Optional<Reminder> findLockedById(@Param("noteId") UUID noteId);
}
