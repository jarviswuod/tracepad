package com.tracepad.sync;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChangeLogRepository extends JpaRepository<ChangeLog, Long> {
    List<ChangeLog> findAllByRowIdIn(Collection<java.util.UUID> rowIds);

    /** A user's rows after a bookmark, oldest first. */
    List<ChangeLog> findByUserIdAndSeqGreaterThanOrderBySeqAsc(java.util.UUID userId, long seq, Pageable page);
}
