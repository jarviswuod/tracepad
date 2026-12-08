package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The {@code devices} table. */
@Entity
@Table(name = "devices")
public class Device extends AssignedId {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String platform;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "last_seen_at")
    private OffsetDateTime lastSeenAt;

    protected Device() {
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** "Laptop", "Phone": shown on other devices, as in "Laptop is editing". */
    public String getName() {
        return name;
    }
}
