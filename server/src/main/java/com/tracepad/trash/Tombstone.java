package com.tracepad.trash;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * The {@code tombstones} table. Tells an offline device to remove a note
 * deleted forever.
 */
@Entity
@Table(name = "tombstones")
public class Tombstone extends AssignedId {
    @Id
    @Column(name = "entity_id")
    private UUID entityId;
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Column(nullable = false)
    private long seq;
    @Column(name = "deleted_at", nullable = false)
    private OffsetDateTime deletedAt;

    protected Tombstone() {
    }

    public Tombstone(UUID entityId, UUID userId, long seq, OffsetDateTime deletedAt) {
        this.entityId = entityId;
        this.userId = userId;
        this.seq = seq;
        this.deletedAt = deletedAt;
    }

    @Override
    public UUID getId() {
        return entityId;
    }
}
