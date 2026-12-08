package com.tracepad.sync;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConflictRepository extends JpaRepository<Conflict, UUID> {
    /** The open conflict whose badged version is this one, if any. */
    Optional<Conflict> findFirstByNoteIdAndConflictingVersionIdAndResolvedAtIsNull(UUID noteId,
            UUID conflictingVersionId);
}
