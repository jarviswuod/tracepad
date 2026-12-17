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

/** The {@code note_versions} table. A version is written once and never changed. */
@Entity
@Table(name = "note_versions")
@Getter
@Setter
public class NoteVersion extends AssignedId {
    @Id
    private UUID id;
    @Column(name = "note_id", nullable = false)
    private UUID noteId;
    @Column(name = "parent_version_id")
    private UUID parentVersionId;
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    @Column(nullable = false)
    private String kind;
    private String title;
    private String body;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "checklist_items", columnDefinition = "jsonb")
    private JsonNode checklistItems;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;
    @Column(name = "received_at", nullable = false)
    private OffsetDateTime receivedAt;

    protected NoteVersion() {
    }

    public NoteVersion(UUID id) {
        this.id = id;
    }

    @Override
    public UUID getId() {
        return id;
    }
}
