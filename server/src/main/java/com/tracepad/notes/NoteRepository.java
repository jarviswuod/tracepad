package com.tracepad.notes;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface NoteRepository extends JpaRepository<Note, UUID> {
    /** The owner of a note, whoever it is. Empty when there is no such note. */
    @Query("select n.userId from Note n where n.id = :id")
    Optional<UUID> findOwnerId(@Param("id") UUID id);

    /** Removes the note. The database cascade removes its versions, ticks, history, labels links and reminder. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Note n where n.id = :id and n.userId = :userId")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);

    /** Every note, of any user, that went to the trash before the cutoff. */
    @Query("select n.id from Note n where n.trashedAt < :cutoff")
    List<UUID> findIdsTrashedBefore(@Param("cutoff") OffsetDateTime cutoff);

    /** The note, locked until the transaction ends, so a push can't restore it halfway through a purge. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Note n where n.id = :id")
    Optional<Note> findLockedById(@Param("id") UUID id);
}
