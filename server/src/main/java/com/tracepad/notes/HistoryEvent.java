package com.tracepad.notes;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.fasterxml.jackson.databind.JsonNode;
import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** The {@code history_events} table. */
@Entity
@Table(name = "history_events")
@Getter
@Setter
public class HistoryEvent extends AssignedId {
    @Id
    private UUID id;
    @Column(name = "note_id", nullable = false)
    private UUID noteId;
    @Column(name = "device_id")
    private UUID deviceId;
    @Column(nullable = false)
    private String type;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private JsonNode payload;
    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt;

    protected HistoryEvent() {
    }

    public HistoryEvent(UUID id) {
        this.id = id;
    }

    @Override
    public UUID getId() {
        return id;
    }
}
