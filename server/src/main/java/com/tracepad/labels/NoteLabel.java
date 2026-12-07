package com.tracepad.labels;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The {@code note_labels} table. {@code is_removed} lets an offline add or remove follow "later wins". */
@Entity
@Table(name = "note_labels")
@IdClass(NoteLabelId.class)
@Getter
@Setter
@NoArgsConstructor
public class NoteLabel {
    @Id
    @Column(name = "note_id")
    private UUID noteId;
    @Id
    @Column(name = "label_id")
    private UUID labelId;
    @Column(name = "is_removed", nullable = false)
    private boolean removed;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public NoteLabel(UUID noteId, UUID labelId) {
        this.noteId = noteId;
        this.labelId = labelId;
    }
}
