package com.tracepad.notes;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** The {@code notes} table. The text lives in {@link NoteVersion}. */
@Entity
@Table(name = "notes")
@Getter
@Setter
public class Note extends AssignedId {
    @Id
    private UUID id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Column(name = "current_version_id")
    private UUID currentVersionId;
    @Column(name = "is_pinned", nullable = false)
    private boolean pinned;
    @Column(name = "is_archived", nullable = false)
    private boolean archived;
    private String color;
    @Column(name = "trashed_at")
    private OffsetDateTime trashedAt;
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;
    @Column(name = "server_updated_at", nullable = false)
    private OffsetDateTime serverUpdatedAt;

    protected Note() {
    }

    public Note(UUID id, UUID userId) {
        this.id = id;
        this.userId = userId;
    }

    @Override
    public UUID getId() {
        return id;
    }
}
