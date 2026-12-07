package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The {@code change_log} table. The server's seq numbers every accepted change. */
@Entity
@Table(name = "change_log")
@Getter
@NoArgsConstructor
public class ChangeLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long seq;
    @Column(name = "row_id", nullable = false, updatable = false)
    private UUID rowId;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Column(name = "device_id", nullable = false, updatable = false)
    private UUID deviceId;
    @Column(name = "entity_type", nullable = false, updatable = false)
    private String entityType;
    @Column(name = "entity_id", nullable = false, updatable = false)
    private UUID entityId;
    @Column(nullable = false, updatable = false)
    private String op;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    private JsonNode payload;
    @Column(name = "client_at", nullable = false, updatable = false)
    private OffsetDateTime clientAt;
    @Column(name = "received_at", nullable = false, updatable = false)
    private OffsetDateTime receivedAt;

    public ChangeLog(UUID rowId, UUID userId, UUID deviceId, String entityType, UUID entityId, String op,
            JsonNode payload, OffsetDateTime clientAt, OffsetDateTime receivedAt) {
        this.rowId = rowId;
        this.userId = userId;
        this.deviceId = deviceId;
        this.entityType = entityType;
        this.entityId = entityId;
        this.op = op;
        this.payload = payload;
        this.clientAt = clientAt;
        this.receivedAt = receivedAt;
    }
}
