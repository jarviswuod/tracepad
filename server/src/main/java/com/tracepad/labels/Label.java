package com.tracepad.labels;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** The {@code labels} table. */
@Entity
@Table(name = "labels")
@Getter
@Setter
public class Label extends AssignedId {
    @Id
    private UUID id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Column(nullable = false)
    private String name;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Label() {
    }

    public Label(UUID id, UUID userId) {
        this.id = id;
        this.userId = userId;
    }

    @Override
    public UUID getId() {
        return id;
    }
}
