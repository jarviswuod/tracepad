package com.tracepad.notes;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NoteRepository extends JpaRepository<Note, UUID> {
    /** The owner of a note, whoever it is. Empty when there is no such note. */
    @Query("select n.userId from Note n where n.id = :id")
    Optional<UUID> findOwnerId(@Param("id") UUID id);

    /** Removes the note. The database cascade removes its versions, ticks, history, labels links and reminder. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Note n where n.id = :id and n.userId = :userId")
    int deleteOwned(@Param("id") UUID id, @Param("userId") UUID userId);
}
