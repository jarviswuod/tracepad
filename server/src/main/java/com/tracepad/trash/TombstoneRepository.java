package com.tracepad.trash;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TombstoneRepository extends JpaRepository<Tombstone, UUID> {
    /**
     * Removes the tombstones written before the cutoff. Their change_log rows stay.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Tombstone t where t.deletedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") OffsetDateTime cutoff);
}
