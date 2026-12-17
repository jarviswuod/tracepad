package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * The {@code conflicts} table. The merged version is the edit that reached the
 * server first. The conflicting version is the later arrival, which gets the
 * badge.
 */
@Entity
@Table(name = "conflicts")
@Getter
@Setter
public class Conflict extends AssignedId {
    @Id
    private UUID id;
    @Column(name = "note_id", nullable = false, updatable = false)
    private UUID noteId;
    @Column(name = "merged_version_id", nullable = false)
    private UUID mergedVersionId;
    @Column(name = "conflicting_version_id", nullable = false)
    private UUID conflictingVersionId;
    @Column(name = "detected_at", nullable = false, updatable = false)
    private OffsetDateTime detectedAt;
    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;
    @Column(name = "chosen_version_id")
    private UUID chosenVersionId;

    protected Conflict() {
    }

    public Conflict(UUID id, UUID noteId) {
        this.id = id;
        this.noteId = noteId;
    }

    @Override
    public UUID getId() {
        return id;
    }
}
