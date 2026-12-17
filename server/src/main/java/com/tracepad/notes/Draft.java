package com.tracepad.notes;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The {@code drafts} table. One row per note and device, so one device's draft
 * never replaces another's.
 */
@Entity
@Table(name = "drafts")
@IdClass(DraftId.class)
@Getter
@Setter
@NoArgsConstructor
public class Draft {
    @Id
    @Column(name = "note_id")
    private UUID noteId;

    @Id
    @Column(name = "device_id")
    private UUID deviceId;

    @Column(name = "base_version_id")
    private UUID baseVersionId;

    @Column(nullable = false)
    private String kind;

    private String title;

    private String body;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "checklist_items", columnDefinition = "jsonb")
    private JsonNode checklistItems;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public Draft(UUID noteId, UUID deviceId) {
        this.noteId = noteId;
        this.deviceId = deviceId;
    }
}
