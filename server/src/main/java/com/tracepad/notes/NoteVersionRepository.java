package com.tracepad.notes;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NoteVersionRepository extends JpaRepository<NoteVersion, UUID> {
    /** The note a version belongs to. Empty when there is no such version. */
    @Query("select v.noteId from NoteVersion v where v.id = :id")
    Optional<UUID> findNoteId(@Param("id") UUID id);

    /**
     * The parent of a version. Empty for a first version or when there is no such
     * version.
     */
    @Query("select v.parentVersionId from NoteVersion v where v.id = :id")
    Optional<UUID> findParentId(@Param("id") UUID id);
}
